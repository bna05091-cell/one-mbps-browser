package com.yejun.onembps;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.ui.PlayerView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Dedicated video player screen (Media3 ExoPlayer).
 *
 * - Plays the detected stream with the browser's User-Agent / Referer / cookies.
 * - Real quality switching on HLS/DASH via DefaultTrackSelector constraints
 *   (maxVideoSize + maxVideoBitrate + forceHighestSupportedBitrate), applied
 *   immediately while playing — no re-buffering.
 * - Quality chips (자동 + each HLS height, e.g. 144p/240p/360p/480p) are built
 *   from the HLS master playlist variants forwarded by filter.js, or fetched
 *   here directly when only the master URL is known.
 * - "외부로 열기" hands the URL to VLC / MX Player / system player through
 *   ACTION_VIEW + createChooser, preferring the variant URL of the selected
 *   quality (e.g. the 360p .m3u8) so the external player starts in low quality.
 */
public class VideoPlayerActivity extends Activity {

    public static final String EXTRA_VIDEO_URL = "videoUrl";
    public static final String EXTRA_PAGE_URL = "pageUrl";
    public static final String EXTRA_USER_AGENT = "userAgent";
    public static final String EXTRA_COOKIES = "cookies";
    public static final String EXTRA_ENABLED = "enabled";
    public static final String EXTRA_MAX_HEIGHT = "maxHeight";
    public static final String EXTRA_MAX_BANDWIDTH = "maxBandwidth";
    public static final String EXTRA_VARIANTS_JSON = "variantsJson";

    private static final int ORIENT_AUTO = 0;
    private static final int ORIENT_LANDSCAPE = 1;
    private static final int ORIENT_PORTRAIT = 2;

    private static final int OVERLAY_TIMEOUT_MS = 4000;

    private ExoPlayer player;
    private DefaultTrackSelector trackSelector;
    private PlayerView playerView;

    private View touchLayer;
    private FrameLayout controlsOverlay;
    private ImageButton btnPlayerBack;
    private ImageButton btnCenterPlay;
    private ImageButton btnPlayPause;
    private TextView txtPlayerInfo;
    private TextView txtPlayerError;
    private TextView btnRotate;
    private TextView btnExternal;
    private TextView txtPos;
    private TextView txtDur;
    private SeekBar seekBar;
    private LinearLayout qualityRow;

    private String videoUrl = "";
    private String pageUrl = "";
    private String userAgent = "";
    private String cookies = "";
    private String videoKind = "";
    private boolean enabledInitial = false;
    private int presetHeight = 0;
    private int presetBandwidth = 0;

    private List<MediaUtils.Variant> variants = new java.util.ArrayList<>();
    /** 0 = 자동(원본/무제한), otherwise the height ceiling in px. */
    private int selectedHeight = 0;
    private boolean singleQuality = false;
    private boolean seeking = false;
    private int orientationMode = ORIENT_AUTO;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable hideOverlayRunnable = new Runnable() {
        @Override
        public void run() {
            if (player != null && player.isPlaying()
                    && txtPlayerError != null && txtPlayerError.getVisibility() != View.VISIBLE) {
                controlsOverlay.setVisibility(View.GONE);
            }
        }
    };

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            handler.postDelayed(this, 500);
        }
    };

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onPlaybackStateChanged(int state) {
            updatePlayPauseUi();
            if (state == Player.STATE_READY) {
                if (txtPlayerError != null) txtPlayerError.setVisibility(View.GONE);
                updateInfo(player != null ? player.getCurrentTracks() : null);
            } else if (state == Player.STATE_BUFFERING) {
                updateInfo(player != null ? player.getCurrentTracks() : null);
            } else if (state == Player.STATE_ENDED) {
                showOverlay();
                updateInfo(player != null ? player.getCurrentTracks() : null);
            }
        }

        @Override
        public void onIsPlayingChanged(boolean isPlaying) {
            updatePlayPauseUi();
            if (isPlaying) scheduleHideOverlay();
            else showOverlay();
        }

        @Override
        public void onTracksChanged(Tracks tracks) {
            maybeDetectSingleQuality(tracks);
            updateInfo(tracks);
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            String msg = error == null ? "알 수 없는 오류" : error.getErrorCodeName();
            if (error != null && error.getMessage() != null && !error.getMessage().isEmpty()) {
                msg = msg + "\n" + error.getMessage();
            }
            if (txtPlayerError != null) {
                txtPlayerError.setText("재생할 수 없어요\n" + msg + "\n\n'↗ 외부로 열기'로 VLC·MX Player에서 열어보세요.");
                txtPlayerError.setVisibility(View.VISIBLE);
            }
            if (controlsOverlay != null) controlsOverlay.setVisibility(View.VISIBLE);
            handler.removeCallbacks(hideOverlayRunnable);
            updateInfo(player != null ? player.getCurrentTracks() : null);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(R.layout.activity_video_player);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enterImmersive();

        Intent intent = getIntent();
        if (intent != null) {
            videoUrl = safe(intent.getStringExtra(EXTRA_VIDEO_URL));
            pageUrl = safe(intent.getStringExtra(EXTRA_PAGE_URL));
            userAgent = safe(intent.getStringExtra(EXTRA_USER_AGENT));
            cookies = safe(intent.getStringExtra(EXTRA_COOKIES));
            enabledInitial = intent.getBooleanExtra(EXTRA_ENABLED, false);
            presetHeight = intent.getIntExtra(EXTRA_MAX_HEIGHT, 0);
            presetBandwidth = intent.getIntExtra(EXTRA_MAX_BANDWIDTH, 0);
            variants = MediaUtils.variantsFromJson(intent.getStringExtra(EXTRA_VARIANTS_JSON));
        }
        videoKind = MediaUtils.mediaKind(videoUrl);

        bindViews();
        setupListeners();

        if (videoUrl.isEmpty()) {
            toast("영상 주소가 비어 있어요");
            finish();
            return;
        }

        if (enabledInitial && presetHeight > 0) {
            selectedHeight = presetHeight;
        } else {
            selectedHeight = 0;
        }
        if (selectedHeight > 0 && !variants.isEmpty()) {
            selectedHeight = resolveChipHeight(selectedHeight);
        }
        singleQuality = isSingleFileKind(videoKind);

        buildQualityChips();
        initPlayer();

        // When we only know the .m3u8 URL (no variantsJson from the page),
        // fetch the master playlist ourselves to discover its real qualities.
        if ("hls".equals(videoKind) && variants.isEmpty()) {
            fetchMasterAsync(videoUrl);
        }

        showOverlay();
    }

    private void bindViews() {
        playerView = findViewById(R.id.playerView);
        touchLayer = findViewById(R.id.touchLayer);
        controlsOverlay = findViewById(R.id.controlsOverlay);
        btnPlayerBack = findViewById(R.id.btnPlayerBack);
        btnCenterPlay = findViewById(R.id.btnCenterPlay);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        txtPlayerInfo = findViewById(R.id.txtPlayerInfo);
        txtPlayerError = findViewById(R.id.txtPlayerError);
        btnRotate = findViewById(R.id.btnRotate);
        btnExternal = findViewById(R.id.btnExternal);
        txtPos = findViewById(R.id.txtPos);
        txtDur = findViewById(R.id.txtDur);
        seekBar = findViewById(R.id.seekBar);
        qualityRow = findViewById(R.id.qualityRow);
    }

    private void setupListeners() {
        btnPlayerBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        touchLayer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showOverlay();
            }
        });

        controlsOverlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                // Tapping empty area of the overlay hides it.
                handler.removeCallbacks(hideOverlayRunnable);
                controlsOverlay.setVisibility(View.GONE);
            }
        });

        btnCenterPlay.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlay();
            }
        });

        btnPlayPause.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                togglePlay();
            }
        });

        btnRotate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cycleOrientation();
            }
        });

        btnExternal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openExternal();
            }
        });

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser && player != null) {
                    long dur = player.getDuration();
                    if (dur > 0) txtPos.setText(formatTime(dur * progress / 1000L));
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
                seeking = true;
                handler.removeCallbacks(hideOverlayRunnable);
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                seeking = false;
                if (player != null) {
                    long dur = player.getDuration();
                    if (dur > 0 && dur != C.TIME_UNSET) {
                        player.seekTo(dur * sb.getProgress() / 1000L);
                    }
                }
                scheduleHideOverlay();
            }
        });
    }

    // ---------- player setup ----------

    private void initPlayer() {
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000);
        if (!userAgent.isEmpty()) http.setUserAgent(userAgent);

        Map<String, String> headers = new HashMap<>();
        if (!pageUrl.isEmpty()) headers.put("Referer", pageUrl);
        if (!cookies.isEmpty()) headers.put("Cookie", cookies);
        if (!headers.isEmpty()) http.setDefaultRequestProperties(headers);

        trackSelector = new DefaultTrackSelector(this);
        applyQualityParameters();

        DefaultMediaSourceFactory msf = new DefaultMediaSourceFactory(http);
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(msf)
                .setTrackSelector(trackSelector)
                .setAudioAttributes(AudioAttributes.DEFAULT, true)
                .setHandleAudioBecomingNoisy(true)
                .build();
        player.addListener(playerListener);
        playerView.setPlayer(player);
        playerView.setUseController(false);
        playerView.setKeepContentOnPlayerReset(true);
        player.setMediaItem(MediaItem.fromUri(videoUrl));
        player.setPlayWhenReady(true);
        player.prepare();
        updatePlayPauseUi();
        updateInfo(null);
    }

    /**
     * Applies the current quality ceiling to the ExoPlayer track selector.
     *
     * With DefaultTrackSelector parameters (maxVideoSize + maxVideoBitrate +
     * forceHighestSupportedBitrate) ExoPlayer immediately re-selects the best
     * track inside the ceiling — switching the HLS variant / DASH
     * representation mid-playback without interrupting buffering.
     */
    private void applyQualityParameters() {
        if (trackSelector == null) return;
        DefaultTrackSelector.Parameters.Builder b = trackSelector.getParameters().buildUpon();
        if (selectedHeight <= 0) {
            b.clearVideoSizeConstraints()
                    .setMaxVideoBitrate(Integer.MAX_VALUE)
                    .setForceHighestSupportedBitrate(false)
                    .setForceLowestBitrate(false)
                    .setExceedVideoConstraintsIfNecessary(true);
        } else {
            int capHeight = selectedHeight;
            int capBitrate = 0;
            MediaUtils.Variant target = MediaUtils.pickVariantForHeight(variants, selectedHeight);
            if (target != null) {
                if (target.height > 0) capHeight = target.height;
                capBitrate = target.bandwidth > 0 ? target.bandwidth : target.averageBandwidth;
            }
            if (capBitrate <= 0) capBitrate = presetBitrateFor(selectedHeight);
            int capBps;
            if (capBitrate <= 0) {
                capBps = Integer.MAX_VALUE;
            } else {
                long withMargin = Math.round(capBitrate * 1.08) + 1;
                capBps = (int) Math.min(Integer.MAX_VALUE, withMargin);
            }
            b.setMaxVideoSize(Integer.MAX_VALUE, capHeight)
                    .setMaxVideoBitrate(capBps)
                    .setForceHighestSupportedBitrate(true)
                    .setForceLowestBitrate(false)
                    .setExceedVideoConstraintsIfNecessary(true);
        }
        trackSelector.setParameters(b.build());
    }

    private int presetBitrateFor(int height) {
        if (height <= 0) return 0;
        if (height == presetHeight && presetBandwidth > 0) return presetBandwidth;
        return MediaUtils.presetBitrateForHeight(height);
    }

    // ---------- quality chips ----------

    private void buildQualityChips() {
        if (qualityRow == null) return;
        qualityRow.removeAllViews();

        if (isSingleFileKind(videoKind) || singleQuality) {
            TextView auto = createChipView("자동 (단일 화질)", 0, false);
            qualityRow.addView(auto);
            TextView note = createChipView("화질 변경 불가", -2, false);
            note.setAlpha(0.65f);
            qualityRow.addView(note);
            updateChipSelection();
            return;
        }

        qualityRow.addView(createChipView("자동", 0, true));

        TreeSet<Integer> heights = new TreeSet<>();
        if (variants != null) {
            for (MediaUtils.Variant v : variants) {
                if (v.height > 0) heights.add(v.height);
            }
        }
        if (heights.isEmpty()) {
            heights.add(144);
            heights.add(240);
            heights.add(360);
            heights.add(480);
        }
        for (int h : heights) {
            qualityRow.addView(createChipView(h + "p", h, true));
        }
        updateChipSelection();
    }

    private TextView createChipView(String label, final int height, boolean clickable) {
        TextView tv = new TextView(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        lp.rightMargin = dp(6);
        tv.setLayoutParams(lp);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), 0, dp(12), 0);
        tv.setSingleLine(true);
        tv.setTag(Integer.valueOf(height));
        tv.setBackgroundResource(R.drawable.bg_video_chip);
        tv.setTextColor(0xFFFFFFFF);
        tv.setClickable(clickable);
        tv.setFocusable(clickable);
        if (clickable) {
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onChipClicked(height);
                }
            });
        }
        return tv;
    }

    private void updateChipSelection() {
        if (qualityRow == null) return;
        for (int i = 0; i < qualityRow.getChildCount(); i++) {
            View child = qualityRow.getChildAt(i);
            if (!(child instanceof TextView)) continue;
            TextView tv = (TextView) child;
            Object tag = tv.getTag();
            if (!(tag instanceof Integer)) continue;
            int h = ((Integer) tag).intValue();
            if (h < 0) continue;
            boolean selected = (h == selectedHeight);
            tv.setBackgroundResource(selected ? R.drawable.bg_video_chip_selected : R.drawable.bg_video_chip);
            tv.setTextColor(selected ? 0xFF05261C : 0xFFFFFFFF);
        }
    }

    private void onChipClicked(int height) {
        if (selectedHeight == height) {
            scheduleHideOverlay();
            return;
        }
        selectedHeight = height;
        applyQualityParameters();
        updateChipSelection();
        updateInfo(player != null ? player.getCurrentTracks() : null);
        if (height <= 0) {
            toast("화질: 자동 (원본)");
        } else {
            MediaUtils.Variant target = MediaUtils.pickVariantForHeight(variants, height);
            if (target != null && target.height > 0) {
                String bw = target.bandwidth > 0
                        ? (" · " + Math.round(target.bandwidth / 1000f) + " kbps") : "";
                toast("화질 변경: " + target.height + "p" + bw);
            } else {
                toast("화질 상한: " + height + "p");
            }
        }
        scheduleHideOverlay();
    }

    private int resolveChipHeight(int want) {
        if (want <= 0) return 0;
        List<Integer> hs = MediaUtils.distinctHeights(variants);
        if (hs.isEmpty()) return want;
        int bestBelow = -1;
        for (int h : hs) {
            if (h == want) return want;
            if (h < want) bestBelow = h;
        }
        if (bestBelow > 0) return bestBelow;
        return hs.get(0);
    }

    // ---------- info / single-quality detection ----------

    private void updateInfo(Tracks tracks) {
        if (txtPlayerInfo == null) return;
        String actual = tracks != null ? selectedVideoFormatText(tracks) : null;
        StringBuilder sb = new StringBuilder();
        if (actual != null) {
            sb.append("지금 ").append(actual);
        } else {
            sb.append(MediaUtils.kindLabel(videoKind)).append(" · ");
            if (player != null && player.getPlaybackState() == Player.STATE_BUFFERING) {
                sb.append("버퍼링…");
            } else {
                sb.append("연결 중…");
            }
        }
        if (singleQuality) {
            // fixed-quality stream; nothing more to say
        } else if (selectedHeight > 0) {
            sb.append("  (상한 ").append(selectedHeight).append("p)");
        } else {
            sb.append("  (자동)");
        }
        txtPlayerInfo.setText(sb.toString());
    }

    private String selectedVideoFormatText(Tracks tracks) {
        try {
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_VIDEO || !g.isSelected()) continue;
                for (int i = 0; i < g.length; i++) {
                    if (!g.isTrackSelected(i)) continue;
                    Format f = g.getTrackFormat(i);
                    StringBuilder sb = new StringBuilder();
                    if (f.height > 0) sb.append(f.height).append("p");
                    else sb.append("영상");
                    int br = f.bitrate > 0 ? f.bitrate : (f.averageBitrate > 0 ? f.averageBitrate : f.peakBitrate);
                    if (br > 0) sb.append(" · ").append(Math.round(br / 1000f)).append(" kbps");
                    if (f.width > 0 && f.height > 0) {
                        sb.append(" · ").append(f.width).append("×").append(f.height);
                    }
                    return sb.toString();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void maybeDetectSingleQuality(Tracks tracks) {
        if (singleQuality || tracks == null) return;
        if (isSingleFileKind(videoKind)) return;
        int videoTracks = 0;
        try {
            for (Tracks.Group g : tracks.getGroups()) {
                if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
                for (int i = 0; i < g.length; i++) {
                    if (g.isTrackSupported(i)) videoTracks++;
                }
            }
        } catch (Exception ignored) {}
        if (videoTracks == 1) {
            singleQuality = true;
            if (selectedHeight != 0) {
                selectedHeight = 0;
                applyQualityParameters();
            }
            buildQualityChips();
            updateInfo(tracks);
        }
    }

    // ---------- master playlist fetch (variant discovery) ----------

    private void fetchMasterAsync(final String url) {
        if (url == null || url.isEmpty()) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                String text = null;
                String finalUrl = url;
                try {
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setInstanceFollowRedirects(true);
                    if (!userAgent.isEmpty()) conn.setRequestProperty("User-Agent", userAgent);
                    if (!pageUrl.isEmpty()) conn.setRequestProperty("Referer", pageUrl);
                    if (!cookies.isEmpty()) conn.setRequestProperty("Cookie", cookies);
                    conn.setRequestProperty("Accept", "*/*");
                    int code = conn.getResponseCode();
                    if (code >= 200 && code < 300) {
                        if (conn.getURL() != null) finalUrl = conn.getURL().toString();
                        InputStream in = conn.getInputStream();
                        ByteArrayOutputStream bo = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int n;
                        int total = 0;
                        while ((n = in.read(buf)) > 0 && total < 1024 * 1024) {
                            bo.write(buf, 0, n);
                            total += n;
                        }
                        in.close();
                        text = bo.toString("UTF-8");
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
                final String fText = text;
                final String fUrl = finalUrl;
                if (fText == null) return;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (fText.indexOf("#EXT-X-STREAM-INF") < 0) return;
                        List<MediaUtils.Variant> parsed = MediaUtils.parseMasterPlaylist(fText, fUrl);
                        if (parsed.isEmpty()) return;
                        variants = parsed;
                        onVariantsUpdated();
                    }
                });
            }
        }, "onembps-master-fetch");
        t.setDaemon(true);
        t.start();
    }

    private void onVariantsUpdated() {
        if (selectedHeight > 0) selectedHeight = resolveChipHeight(selectedHeight);
        applyQualityParameters();
        buildQualityChips();
        updateInfo(player != null ? player.getCurrentTracks() : null);
    }

    // ---------- external player ----------

    private void openExternal() {
        String targetUrl = videoUrl;
        String note;
        if (selectedHeight > 0 && variants != null && !variants.isEmpty()) {
            MediaUtils.Variant v = MediaUtils.pickVariantForHeight(variants, selectedHeight);
            if (v != null && v.url != null && !v.url.isEmpty()) {
                targetUrl = v.url;
                note = (v.height > 0 ? v.height + "p" : "저화질") + " 직통 주소";
            } else {
                note = "원본 주소";
            }
        } else if (selectedHeight > 0) {
            note = "원본 주소 (화질 제한은 외부 앱에서 조절)";
        } else {
            note = "원본/자동 주소";
        }

        String mime = MediaUtils.mimeForUrl(targetUrl, videoKind);
        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(Uri.parse(targetUrl), mime);
        String title = "1Mbps 브라우저"
                + (selectedHeight > 0 && !singleQuality ? (" · " + selectedHeight + "p") : "");
        view.putExtra(Intent.EXTRA_TITLE, title);
        view.putExtra("title", title);

        // Standard-ish header extras for players that read them (UA + Referer
        // only — cookies are never handed to third-party apps).
        java.util.ArrayList<String> headerList = new java.util.ArrayList<>();
        if (!userAgent.isEmpty()) headerList.add("User-Agent: " + userAgent);
        if (!pageUrl.isEmpty()) headerList.add("Referer: " + pageUrl);
        if (!headerList.isEmpty()) {
            view.putExtra("headers", headerList.toArray(new String[0]));
        }
        if (!pageUrl.isEmpty()) view.putExtra("Referer", pageUrl);
        if (!userAgent.isEmpty()) view.putExtra("User-Agent", userAgent);

        try {
            List<ResolveInfo> targets = getPackageManager().queryIntentActivities(view, 0);
            if (targets == null || targets.isEmpty()) {
                toast("외부에서 열 수 있는 플레이어 앱이 없어요.\nVLC·MX Player 등을 설치해 주세요.");
                return;
            }
            Intent chooser = Intent.createChooser(view, "외부 플레이어로 열기 · " + note);
            startActivity(chooser);
            toast("외부 플레이어로 여는 중: " + note);
        } catch (ActivityNotFoundException e) {
            toast("외부 플레이어 앱이 없어요.\nVLC·MX Player 등을 설치해 주세요.");
        } catch (Exception e) {
            toast("외부 플레이어로 열 수 없어요: " + e.getClass().getSimpleName());
        }
    }

    // ---------- playback controls ----------

    private void togglePlay() {
        if (player == null) return;
        if (player.getPlaybackState() == Player.STATE_ENDED) {
            player.seekTo(0);
            player.setPlayWhenReady(true);
            showOverlay();
            return;
        }
        if (player.isPlaying()) player.pause();
        else {
            player.setPlayWhenReady(true);
            showOverlay();
        }
    }

    private void updatePlayPauseUi() {
        boolean playing = player != null && player.isPlaying();
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
        }
        if (btnCenterPlay != null) {
            btnCenterPlay.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            boolean ended = player != null && player.getPlaybackState() == Player.STATE_ENDED;
            btnCenterPlay.setVisibility(playing && !ended ? View.GONE : View.VISIBLE);
        }
    }

    private void updateProgress() {
        if (player == null || seekBar == null) return;
        long pos = Math.max(0, player.getCurrentPosition());
        long dur = player.getDuration();
        if (dur == C.TIME_UNSET || dur < 0) dur = 0;
        if (!seeking) {
            int prog = dur > 0 ? (int) Math.max(0, Math.min(1000, (pos * 1000L) / dur)) : 0;
            seekBar.setProgress(prog);
        }
        txtPos.setText(formatTime(pos));
        txtDur.setText(formatTime(dur));
    }

    private static String formatTime(long ms) {
        long totalSec = Math.max(0, ms / 1000L);
        long h = totalSec / 3600;
        long m = (totalSec % 3600) / 60;
        long s = totalSec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    // ---------- overlay ----------

    private void showOverlay() {
        if (controlsOverlay == null) return;
        controlsOverlay.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideOverlayRunnable);
        if (player != null && player.isPlaying()) {
            handler.postDelayed(hideOverlayRunnable, OVERLAY_TIMEOUT_MS);
        }
        updatePlayPauseUi();
        updateProgress();
    }

    private void scheduleHideOverlay() {
        showOverlay();
    }

    // ---------- orientation / immersive ----------

    private void cycleOrientation() {
        orientationMode = (orientationMode + 1) % 3;
        if (orientationMode == ORIENT_AUTO) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
            btnRotate.setText("화면: 자동");
            toast("화면: 자동 회전");
        } else if (orientationMode == ORIENT_LANDSCAPE) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            btnRotate.setText("화면: 가로 고정");
            toast("화면: 가로 고정");
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            btnRotate.setText("화면: 세로 고정");
            toast("화면: 세로 고정");
        }
        scheduleHideOverlay();
    }

    private void enterImmersive() {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    // ---------- helpers ----------

    private static boolean isSingleFileKind(String kind) {
        return "mp4".equals(kind) || "webm".equals(kind) || "mov".equals(kind);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String msg) {
        try {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {}
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    // ---------- lifecycle ----------

    @Override
    protected void onResume() {
        super.onResume();
        enterImmersive();
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
        if (controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE) {
            showOverlay();
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tickRunnable);
        handler.removeCallbacks(hideOverlayRunnable);
        if (player != null) {
            try { player.pause(); } catch (Exception ignored) {}
        }
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterImmersive();
    }

    @Override
    public void onBackPressed() {
        finish();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (player != null) {
            try {
                player.removeListener(playerListener);
                player.release();
            } catch (Exception ignored) {}
            player = null;
        }
        if (playerView != null) {
            try { playerView.setPlayer(null); } catch (Exception ignored) {}
        }
        super.onDestroy();
    }
}
