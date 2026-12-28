/*!
 * 1Mbps Browser — auto low-quality stream filter (assets/filter.js) v1.1.1
 *
 * Injected into every page by the Android app (MainActivity). Pure ES5, no
 * external dependencies, and strictly fail-safe: any error or unexpected
 * input returns the original response untouched so video playback never
 * breaks.
 *
 * - HLS (.m3u8) master playlists : keeps variants within the chosen
 *   height / bitrate ceiling (always keeps at least the lowest one).
 * - DASH (.mpd) manifests         : filters video Representation elements
 *   the same way (DRM/ContentProtection manifests are passed through).
 * - Media playlists (#EXTINF) and everything else are never modified.
 * - Wraps window.fetch and XMLHttpRequest; also gives light assists to
 *   Video.js / JW Player / Plyr quality APIs.
 *
 * App → page API:
 *   window.__ONEMBPS_SET__(enabled, maxHeight, maxBps)
 *   window.__ONEMBPS_SETTINGS__  { enabled, height, maxBps }
 *   window.__ONEMBPS_COUNT__     number of manifests filtered on this page
 *
 * Page → app bridge (window.AndroidBridge, provided by the Android app):
 *   onMediaDetected(url, kind)             media stream URL seen (hls/dash/mp4/webm/mov)
 *   onMediaResponse(url, kind, status)     same, with the HTTP status the page got (200 etc.)
 *   onHlsVariants(masterUrl, variantsJson) every variant of an HLS master playlist
 *   onVideoPlay(src, preview)              a <video> element started playing
 */
(function () {
  'use strict';

  var isBrowser = (typeof window !== 'undefined') && (typeof document !== 'undefined');
  var root = isBrowser ? window : (typeof globalThis !== 'undefined' ? globalThis : this);

  var MAX_MANIFEST_BYTES = 3 * 1024 * 1024;
  var HUGE = 9007199254740991;

  // ---------- state ----------
  var state = { enabled: true, height: 360, maxBps: 850000 };

  function setSettings(enabled, height, maxBps) {
    try {
      state.enabled = !!enabled;
      var h = parseInt(height, 10);
      if (isFinite(h) && h > 0) state.height = h;
      var b = parseInt(maxBps, 10);
      if (isFinite(b) && b > 0) state.maxBps = b;
      if (root) {
        root.__ONEMBPS_SETTINGS__ = { enabled: state.enabled, height: state.height, maxBps: state.maxBps };
      }
      if (isBrowser && state.enabled) {
        try { assistPlayersSoon(); } catch (e) {}
      }
    } catch (e) {}
  }

  function bumpCount() {
    try {
      root.__ONEMBPS_COUNT__ = (root.__ONEMBPS_COUNT__ || 0) + 1;
    } catch (e) {}
  }

  // ---------- Android bridge (media detection) ----------
  function getBridge() {
    try {
      if (isBrowser && window.AndroidBridge) return window.AndroidBridge;
    } catch (e) {}
    return null;
  }

  function reportMedia(url, kind, status) {
    try {
      var b = getBridge();
      if (!b || !url) return;
      var st = (typeof status === 'number' && isFinite(status) && status > 0) ? Math.floor(status) : 0;
      if (typeof b.onMediaResponse === 'function') {
        b.onMediaResponse(String(url), String(kind || 'net'), st);
      } else if (typeof b.onMediaDetected === 'function') {
        b.onMediaDetected(String(url), String(kind || 'net'));
      }
    } catch (e) {}
  }

  function reportVariants(masterUrl, variants) {
    try {
      var b = getBridge();
      if (!b || !masterUrl || !variants) return;
      if (typeof JSON === 'undefined' || typeof JSON.stringify !== 'function') return;
      if (typeof b.onHlsVariants === 'function') b.onHlsVariants(String(masterUrl), JSON.stringify(variants));
    } catch (e) {}
  }

  function reportVideoPlay(src, preview) {
    try {
      var b = getBridge();
      if (!b) return;
      if (typeof b.onVideoPlay === 'function') b.onVideoPlay(String(src || ''), !!preview);
    } catch (e) {}
  }

  // ---------- HLS helpers ----------
  function parseAttributeList(text) {
    var attrs = {};
    if (!text) return attrs;
    var i = 0, n = text.length;
    while (i < n) {
      while (i < n && (text.charAt(i) === ' ' || text.charAt(i) === ',')) i++;
      if (i >= n) break;
      var eq = text.indexOf('=', i);
      if (eq === -1) break;
      var key = text.substring(i, eq).trim().toUpperCase();
      i = eq + 1;
      var val = '';
      if (text.charAt(i) === '"') {
        var end = text.indexOf('"', i + 1);
        if (end === -1) { val = text.substring(i + 1); i = n; }
        else { val = text.substring(i + 1, end); i = end + 1; }
      } else {
        var comma = text.indexOf(',', i);
        if (comma === -1) { val = text.substring(i); i = n; }
        else { val = text.substring(i, comma); i = comma; }
      }
      if (key) attrs[key] = val.trim();
      if (i < n && text.charAt(i) === ',') i++;
    }
    return attrs;
  }

  function parseResolution(res) {
    if (!res) return { width: 0, height: 0 };
    var m = /^(\d+)x(\d+)$/i.exec(String(res).trim());
    if (!m) return { width: 0, height: 0 };
    return { width: parseInt(m[1], 10) || 0, height: parseInt(m[2], 10) || 0 };
  }

  function variantScore(e) {
    var bw = e.bandwidth || e.average || 0;
    if (bw > 0) return bw;
    if (e.height > 0) return e.height * 4000;
    return HUGE;
  }

  function variantFits(e) {
    if (!e.height && !e.bandwidth && !e.average) return true;
    var hOk = (!e.height) || (e.height <= state.height);
    var bw = e.bandwidth || e.average || 0;
    var bOk = (!bw) || (bw <= state.maxBps);
    return hOk && bOk;
  }

  function lowestVariant(entries) {
    var best = entries[0];
    var bestScore = variantScore(best);
    for (var i = 1; i < entries.length; i++) {
      var s = variantScore(entries[i]);
      if (s < bestScore) { best = entries[i]; bestScore = s; }
    }
    return best;
  }

  // Keeps every #EXT-X-STREAM-INF variant within the limits; if none fit,
  // keeps only the lowest-quality variant. Everything else (headers,
  // #EXT-X-MEDIA, relative URIs, query strings) is preserved verbatim.
  function filterHlsMaster(text) {
    if (typeof text !== 'string' || text.indexOf('#EXT-X-STREAM-INF') === -1) return text;
    var eol = text.indexOf('\r\n') !== -1 ? '\r\n' : '\n';
    var rawLines = text.split(/\r?\n/);
    var entries = [];
    var i, j, k;

    for (i = 0; i < rawLines.length; i++) {
      var line = rawLines[i];
      if (line.lastIndexOf('#EXT-X-STREAM-INF', 0) === 0) {
        var colon = line.indexOf(':');
        var attrs = parseAttributeList(colon === -1 ? '' : line.substring(colon + 1));
        j = i + 1;
        while (j < rawLines.length && rawLines[j].trim() === '') j++;
        if (j < rawLines.length && rawLines[j].charAt(0) !== '#') {
          var res = parseResolution(attrs.RESOLUTION);
          entries.push({
            start: i,
            uri: j,
            bandwidth: parseInt(attrs.BANDWIDTH || '0', 10) || 0,
            average: parseInt(attrs['AVERAGE-BANDWIDTH'] || '0', 10) || 0,
            width: res.width,
            height: res.height
          });
          i = j;
        }
      }
    }
    if (entries.length < 2) return text;

    var fits = [];
    for (k = 0; k < entries.length; k++) {
      if (variantFits(entries[k])) fits.push(entries[k]);
    }
    var keep = fits.length > 0 ? fits : [lowestVariant(entries)];
    if (keep.length >= entries.length) return text; // nothing would be removed

    var keepSet = {};
    for (k = 0; k < keep.length; k++) keepSet[keep[k].start] = true;

    var dropLines = {};
    for (k = 0; k < entries.length; k++) {
      if (!keepSet[entries[k].start]) {
        for (var t = entries[k].start; t <= entries[k].uri; t++) dropLines[t] = true;
      }
    }

    var out = [];
    for (k = 0; k < rawLines.length; k++) {
      if (!dropLines[k]) out.push(rawLines[k]);
    }
    if (out.length >= rawLines.length) return text;
    bumpCount();
    return out.join(eol);
  }

  // ---------- DASH helpers ----------
  function byLocalName(doc, name) {
    try {
      var list = doc.getElementsByTagNameNS ? doc.getElementsByTagNameNS('*', name) : null;
      if (list && list.length) return list;
    } catch (e) {}
    try { return doc.getElementsByTagName(name) || []; } catch (e2) { return []; }
  }

  function isVideoAdaptationSet(set) {
    try {
      var ct = (set.getAttribute('contentType') || '').toLowerCase();
      if (ct) return ct === 'video';
      var mt = (set.getAttribute('mimeType') || '').toLowerCase();
      if (mt) return mt.indexOf('video/') === 0;
      var kids = set.childNodes || [];
      for (var i = 0; i < kids.length; i++) {
        var c = kids[i];
        if (c.nodeType === 1 && String(c.localName || c.nodeName).toLowerCase() === 'representation') {
          var rmt = (c.getAttribute('mimeType') || '').toLowerCase();
          if (rmt.indexOf('video/') === 0) return true;
          if (c.getAttribute('height')) return true;
        }
      }
    } catch (e) {}
    return false;
  }

  function dashScore(info) {
    if (info.bandwidth > 0) return info.bandwidth;
    if (info.height > 0) return info.height * 4000;
    return HUGE;
  }

  function filterDash(text) {
    if (typeof text !== 'string') return text;
    if (!/<(?:[\w-]+:)?MPD[\s>]/i.test(text)) return text;
    // DRM-protected manifests are passed through untouched.
    if (/<(?:[\w-]+:)?ContentProtection[\s>\/]/i.test(text)) return text;
    if (typeof DOMParser === 'undefined' || typeof XMLSerializer === 'undefined') return text;

    var doc;
    try {
      doc = new DOMParser().parseFromString(text, 'application/xml');
    } catch (e) { return text; }
    if (!doc || !doc.documentElement) return text;
    try {
      if (byLocalName(doc, 'parsererror').length > 0) return text;
    } catch (e) {}

    var changed = false;
    var sets = byLocalName(doc, 'AdaptationSet');
    for (var i = 0; i < sets.length; i++) {
      var set = sets[i];
      if (!isVideoAdaptationSet(set)) continue;
      var reps = [];
      for (var c = set.firstChild; c; c = c.nextSibling) {
        if (c.nodeType === 1 && String(c.localName || c.nodeName).toLowerCase() === 'representation') reps.push(c);
      }
      if (reps.length < 2) continue;

      var infos = [];
      var r;
      for (r = 0; r < reps.length; r++) {
        infos.push({
          el: reps[r],
          height: parseInt(reps[r].getAttribute('height') || '0', 10) || 0,
          bandwidth: parseInt(reps[r].getAttribute('bandwidth') || '0', 10) || 0
        });
      }

      var fits = [];
      for (r = 0; r < infos.length; r++) {
        var info = infos[r];
        var hOk = (!info.height) || (info.height <= state.height);
        var bOk = (!info.bandwidth) || (info.bandwidth <= state.maxBps);
        if (hOk && bOk) fits.push(info);
      }

      var keep;
      if (fits.length > 0) {
        if (fits.length >= infos.length) continue; // nothing to remove
        keep = fits;
      } else {
        var lowest = infos[0];
        var lowScore = dashScore(lowest);
        for (r = 1; r < infos.length; r++) {
          var sc = dashScore(infos[r]);
          if (sc < lowScore) { lowest = infos[r]; lowScore = sc; }
        }
        keep = [lowest];
      }

      var keepEls = [];
      for (r = 0; r < keep.length; r++) keepEls.push(keep[r].el);
      for (r = 0; r < infos.length; r++) {
        if (keepEls.indexOf(infos[r].el) === -1) {
          try { set.removeChild(infos[r].el); changed = true; } catch (e) {}
        }
      }
    }
    if (!changed) return text;

    var out;
    try { out = new XMLSerializer().serializeToString(doc); } catch (e) { return text; }
    if (!out) return text;
    var decl = /^\s*(<\?xml[^>]*\?>)/.exec(text);
    if (decl && out.indexOf('<?xml') !== 0) out = decl[1] + '\n' + out;
    bumpCount();
    return out;
  }

  // ---------- manifest dispatcher ----------
  function filterManifest(text) {
    if (typeof text !== 'string' || text.length === 0) return text;
    if (!state.enabled) return text;
    if (text.length > MAX_MANIFEST_BYTES) return text;
    try {
      if (text.indexOf('#EXT-X-STREAM-INF') !== -1) {
        return filterHlsMaster(text);
      }
      if (text.indexOf('#EXTM3U') !== -1 || text.indexOf('#EXTINF') !== -1) {
        // Media playlist / single-variant playlist: never touch.
        return text;
      }
      if (/<(?:[\w-]+:)?MPD[\s>]/i.test(text)) {
        return filterDash(text);
      }
    } catch (e) {}
    return text;
  }

  // ---------- URL / content-type detection ----------
  function absoluteUrl(url) {
    try {
      var base = (typeof location !== 'undefined' && location && location.href) ? location.href : undefined;
      return new URL(String(url), base).href;
    } catch (e) {
      return String(url || '');
    }
  }

  function looksLikeManifestUrl(url) {
    if (!url) return false;
    var u = absoluteUrl(url).toLowerCase();
    if (u.indexOf('blob:') === 0 || u.indexOf('data:') === 0) return false;
    if (/\.m3u8($|[?#])/.test(u)) return true;
    if (/\.mpd($|[?#])/.test(u)) return true;
    if (/[?&](?:format|type|ext|output)=(?:m3u8|mpd)(?:&|#|$)/.test(u)) return true;
    return false;
  }

  function looksLikeManifestContentType(ct) {
    if (!ct) return false;
    var s = String(ct).toLowerCase();
    return s.indexOf('mpegurl') !== -1 || s.indexOf('m3u8') !== -1 ||
      s.indexOf('dash+xml') !== -1 || s.indexOf('vnd.apple') !== -1;
  }

  // ---------- media URL / HLS variant detection (for Android bridge) ----------
  function looksLikeMediaUrl(url) {
    if (!url) return false;
    var u = absoluteUrl(url).toLowerCase();
    if (u.indexOf('blob:') === 0 || u.indexOf('data:') === 0) return false;
    if (/\.(m3u8|mpd|mp4|m4v|webm|mov)(?:$|[?#])/.test(u)) return true;
    if (/[?&](?:format|type|ext|output)=(?:m3u8|mpd|mp4)(?:&|#|$)/.test(u)) return true;
    return false;
  }

  function mediaKind(url) {
    if (!url) return '';
    var u = absoluteUrl(url).toLowerCase();
    if (/\.m3u8(?:$|[?#])/.test(u) || /[?&](?:format|type|ext|output)=m3u8(?:&|#|$)/.test(u)) return 'hls';
    if (/\.mpd(?:$|[?#])/.test(u) || /[?&](?:format|type|ext|output)=mpd(?:&|#|$)/.test(u)) return 'dash';
    if (/\.(?:mp4|m4v)(?:$|[?#])/.test(u) || /[?&](?:format|type|ext|output)=mp4(?:&|#|$)/.test(u)) return 'mp4';
    if (/\.webm(?:$|[?#])/.test(u)) return 'webm';
    if (/\.mov(?:$|[?#])/.test(u)) return 'mov';
    return '';
  }

  function mediaKindFromContentType(ct) {
    if (!ct) return '';
    var s = String(ct).toLowerCase();
    if (s.indexOf('mpegurl') !== -1 || s.indexOf('m3u8') !== -1 || s.indexOf('vnd.apple') !== -1) return 'hls';
    if (s.indexOf('dash+xml') !== -1) return 'dash';
    if (s.indexOf('video/mp4') !== -1) return 'mp4';
    if (s.indexOf('video/webm') !== -1) return 'webm';
    if (s.indexOf('video/quicktime') !== -1) return 'mov';
    if (s.indexOf('video/') === 0) return 'video';
    return '';
  }

  function resolveUrl(uri, base) {
    try {
      var b = base || (typeof location !== 'undefined' && location ? location.href : undefined);
      return new URL(String(uri), b).href;
    } catch (e) {
      try { return absoluteUrl(uri); } catch (e2) { return String(uri || ''); }
    }
  }

  // Parses ALL variants of an HLS master playlist (no filtering) so the
  // Android player can offer real quality buttons.
  function parseHlsVariants(text, baseUrl) {
    var out = [];
    if (typeof text !== 'string' || text.indexOf('#EXT-X-STREAM-INF') === -1) return out;
    var lines = text.split(/\r?\n/);
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i];
      if (line.lastIndexOf('#EXT-X-STREAM-INF', 0) !== 0) continue;
      var colon = line.indexOf(':');
      var attrs = parseAttributeList(colon === -1 ? '' : line.substring(colon + 1));
      var j = i + 1;
      while (j < lines.length && lines[j].trim() === '') j++;
      if (j >= lines.length || lines[j].charAt(0) === '#') continue;
      var uri = lines[j].trim();
      var res = parseResolution(attrs.RESOLUTION);
      var bw = parseInt(attrs.BANDWIDTH || '0', 10) || 0;
      var avg = parseInt(attrs['AVERAGE-BANDWIDTH'] || '0', 10) || 0;
      var h = res.height || 0;
      out.push({
        url: resolveUrl(uri, baseUrl),
        width: res.width || 0,
        height: h,
        bandwidth: bw || avg,
        averageBandwidth: avg,
        label: h > 0 ? (h + 'p') : (bw > 0 ? (Math.round(bw / 1000) + 'k') : '자동')
      });
      i = j;
    }
    var seen = {};
    var uniq = [];
    for (var k = 0; k < out.length; k++) {
      if (seen[out[k].url]) continue;
      seen[out[k].url] = true;
      uniq.push(out[k]);
    }
    uniq.sort(function (a, b) {
      var ha = a.height || 0, hb = b.height || 0;
      if (ha !== hb) return ha - hb;
      return (a.bandwidth || 0) - (b.bandwidth || 0);
    });
    return uniq;
  }

  function detectHlsVariants(text, url, status) {
    try {
      if (typeof text !== 'string' || text.indexOf('#EXT-X-STREAM-INF') === -1) return false;
      var variants = parseHlsVariants(text, url);
      if (!variants || variants.length === 0) return false;
      reportMedia(url, 'hls', status);
      reportVariants(url, variants);
      return true;
    } catch (e) { return false; }
  }

  function headerTooLarge(getHeader) {
    try {
      var len = parseInt(getHeader('content-length') || '0', 10);
      if (len && len > MAX_MANIFEST_BYTES) return true;
    } catch (e) {}
    return false;
  }

  // ---------- fetch wrapper ----------
  function patchFetch() {
    if (typeof window.fetch !== 'function') return;
    var origFetch = window.fetch;
    if (origFetch.__onembpsWrapped) return;

    var wrapped = function (input, init) {
      var reqUrl = '';
      try {
        if (typeof input === 'string') reqUrl = input;
        else if (input && typeof input.url === 'string') reqUrl = input.url;
        else if (input && typeof input.toString === 'function') reqUrl = String(input);
      } catch (e) {}
      var absReq = '';
      try { absReq = reqUrl ? absoluteUrl(reqUrl) : ''; } catch (e) {}
      if (absReq && looksLikeMediaUrl(absReq)) {
        try { reportMedia(absReq, mediaKind(absReq) || 'net'); } catch (e) {}
      }
      var promise = origFetch.apply(this, arguments);

      return promise.then(function (res) {
        try {
          if (!res) return res;
          var ct = '';
          try { ct = res.headers ? (res.headers.get('content-type') || '') : ''; } catch (e) {}
          var resUrl = '';
          try { resUrl = res.url || ''; } catch (e) {}
          var effUrl = resUrl || absReq;
          if (effUrl && looksLikeMediaUrl(effUrl)) {
            try { reportMedia(effUrl, mediaKind(effUrl) || 'net', res.status); } catch (e) {}
          }
          if (res.status && (res.status < 200 || res.status >= 300)) return res;
          if (!looksLikeManifestUrl(reqUrl) && !looksLikeManifestUrl(resUrl)
              && !looksLikeManifestUrl(effUrl) && !looksLikeManifestContentType(ct)) return res;
          if (typeof res.clone !== 'function') return res;
          if (res.headers && headerTooLarge(function (n) { return res.headers.get(n); })) return res;

          return res.clone().text().then(function (text) {
            try {
              // Detection runs whether 1M mode is ON or OFF.
              try { detectHlsVariants(text, effUrl, res.status); } catch (e) {}
              if (!state.enabled) return res;
              var out = filterManifest(text);
              if (typeof out !== 'string' || out === text) return res;
              var headers = new Headers(res.headers);
              headers.delete('content-length');
              headers.delete('content-encoding');
              var replaced = new Response(out, {
                status: res.status,
                statusText: res.statusText,
                headers: headers
              });
              try {
                Object.defineProperty(replaced, 'url', { value: effUrl });
                Object.defineProperty(replaced, 'redirected', { value: !!res.redirected });
              } catch (e2) {}
              return replaced;
            } catch (e) { return res; }
          }).catch(function () { return res; });
        } catch (e) { return res; }
      });
    };
    wrapped.__onembpsWrapped = true;
    try { window.fetch = wrapped; } catch (e) {}
  }

  // ---------- XMLHttpRequest wrapper ----------
  function hookXhrInstance(xhr, url, descText, descResponse) {
    var computed = false;
    var useFiltered = false;
    var filteredText = null;

    function compute() {
      if (computed) return;
      if (xhr.readyState !== 4) return;
      computed = true;
      try {
        var status = xhr.status || 0;
        if (status < 200 || status >= 300) return;
        var rt = xhr.responseType || '';
        if (rt !== '' && rt !== 'text' && rt !== 'arraybuffer') return;
        var ct = '';
        try { ct = xhr.getResponseHeader('content-type') || ''; } catch (e) {}
        var resUrl = '';
        try { resUrl = xhr.responseURL || ''; } catch (e2) {}
        var effUrl = resUrl || absoluteUrl(url);
        // Keep the page-observed HTTP status (200 OK etc.) for every media URL.
        if (looksLikeMediaUrl(effUrl)) {
          try { reportMedia(effUrl, mediaKind(effUrl) || 'net', status); } catch (e2) {}
        }
        if (!looksLikeManifestUrl(url) && !looksLikeManifestUrl(resUrl) && !looksLikeManifestContentType(ct)) return;
        if (headerTooLarge(function (n) { return xhr.getResponseHeader(n); })) return;
        var text;
        if (rt === 'arraybuffer') {
          var buf = descResponse.get.call(xhr);
          if (!buf || !buf.byteLength || buf.byteLength > MAX_MANIFEST_BYTES) return;
          if (typeof TextDecoder === 'undefined') return;
          text = new TextDecoder('utf-8').decode(new Uint8Array(buf));
        } else {
          text = descText.get.call(xhr);
        }
        if (typeof text !== 'string' || !text) return;
        // Detection runs whether 1M mode is ON or OFF.
        try { detectHlsVariants(text, effUrl, status); } catch (e) {}
        if (!state.enabled) return;
        var out = filterManifest(text);
        if (typeof out === 'string' && out !== text) {
          filteredText = out;
          useFiltered = true;
        }
      } catch (e) {
        useFiltered = false;
        filteredText = null;
      }
    }

    try {
      Object.defineProperty(xhr, 'responseText', {
        configurable: true,
        get: function () {
          try { compute(); } catch (e) {}
          if (useFiltered) return filteredText;
          return descText.get.call(xhr);
        }
      });
      Object.defineProperty(xhr, 'response', {
        configurable: true,
        get: function () {
          try { compute(); } catch (e) {}
          if (useFiltered) {
            try {
              var rt = xhr.responseType || '';
              if (rt === '' || rt === 'text') return filteredText;
              if (rt === 'arraybuffer') {
                if (typeof TextEncoder === 'undefined') return descResponse.get.call(xhr);
                var encoded = new TextEncoder().encode(filteredText);
                return encoded.buffer.slice(encoded.byteOffset, encoded.byteOffset + encoded.byteLength);
              }
            } catch (e) {}
          }
          return descResponse.get.call(xhr);
        }
      });
    } catch (e) {}
  }

  function patchXhr() {
    if (typeof XMLHttpRequest === 'undefined' || !XMLHttpRequest.prototype) return;
    var proto = XMLHttpRequest.prototype;
    if (proto.__onembpsPatched) return;
    var origOpen = proto.open;
    var origSend = proto.send;
    var descText, descResponse;
    try {
      descText = Object.getOwnPropertyDescriptor(proto, 'responseText');
      descResponse = Object.getOwnPropertyDescriptor(proto, 'response');
    } catch (e) {}
    if (!descText || !descText.get || !descResponse || !descResponse.get) return;

    proto.open = function (method, url) {
      try {
        var s = (url === undefined || url === null) ? '' : String(url);
        this.__onembps_url = s;
        if (s) {
          var abs = absoluteUrl(s);
          if (looksLikeMediaUrl(abs)) reportMedia(abs, mediaKind(abs) || 'net', 0);
        }
      } catch (e) {}
      return origOpen.apply(this, arguments);
    };

    proto.send = function () {
      try {
        var xhr = this;
        var url = xhr.__onembps_url || '';
        if (url && (state.enabled || looksLikeManifestUrl(url) || looksLikeMediaUrl(url))) {
          hookXhrInstance(xhr, url, descText, descResponse);
        }
      } catch (e) {}
      return origSend.apply(this, arguments);
    };

    proto.__onembpsPatched = true;
  }

  // ---------- player assists (best-effort, never throws) ----------
  function levelScore(lv) {
    var h = lv.height ? lv.height * 1000000 : 0;
    return h + (lv.bitrate || 0);
  }

  function lowestLevelIndex(levels) {
    var idx = 0, low = Infinity;
    for (var i = 0; i < levels.length; i++) {
      var s = levels[i].height ? (levels[i].height * 1000000 + (levels[i].bitrate || 0)) : (levels[i].bitrate || HUGE);
      if (s < low) { low = s; idx = i; }
    }
    return idx;
  }

  function bestFitIndex(levels) {
    var best = -1, bestScore = -1;
    for (var i = 0; i < levels.length; i++) {
      var lv = levels[i];
      var hOk = (!lv.height) || (lv.height <= state.height);
      var bOk = (!lv.bitrate) || (lv.bitrate <= state.maxBps);
      if (!hOk || !bOk) continue;
      var s = levelScore(lv);
      if (s > bestScore) { bestScore = s; best = i; }
    }
    if (best >= 0) return best;
    return lowestLevelIndex(levels);
  }

  function assistVideoJs() {
    if (!window.videojs || typeof window.videojs.getPlayers !== 'function') return;
    var players = window.videojs.getPlayers();
    if (!players) return;
    for (var id in players) {
      if (!Object.prototype.hasOwnProperty.call(players, id)) continue;
      try {
        var p = players[id];
        if (!p || typeof p.qualityLevels !== 'function') continue;
        var list = p.qualityLevels();
        if (!list || !list.length || list.length < 2) continue;
        var levels = [];
        var i;
        for (i = 0; i < list.length; i++) {
          levels.push({
            index: i,
            height: list[i].height || 0,
            bitrate: list[i].bitrate || list[i].bandwidth || 0
          });
        }
        var fits = [];
        for (i = 0; i < levels.length; i++) {
          var hOk = (!levels[i].height) || (levels[i].height <= state.height);
          var bOk = (!levels[i].bitrate) || (levels[i].bitrate <= state.maxBps);
          if (hOk && bOk) fits.push(i);
        }
        if (fits.length >= levels.length) continue;
        var targetSet = fits.length > 0 ? fits : [lowestLevelIndex(levels)];
        for (i = 0; i < levels.length; i++) {
          var want = targetSet.indexOf(i) !== -1;
          try { if (list[i].enabled !== want) list[i].enabled = want; } catch (e) {}
        }
      } catch (e) {}
    }
  }

  function assistJwPlayer() {
    if (typeof window.jwplayer !== 'function') return;
    var jw = null;
    try { jw = window.jwplayer(); } catch (e) {}
    if (!jw) return;
    try {
      if (typeof jw.getQualityLevels !== 'function' || typeof jw.setCurrentQuality !== 'function') return;
      var raw = jw.getQualityLevels();
      if (!raw || raw.length < 2) return;
      var levels = [];
      var i;
      for (i = 0; i < raw.length; i++) {
        var lv = raw[i] || {};
        levels.push({
          index: i,
          height: lv.height || 0,
          bitrate: lv.bitrate || lv.bandwidth || 0
        });
      }
      var pick = bestFitIndex(levels);
      var cur = -1;
      try { cur = jw.getCurrentQuality(); } catch (e2) {}
      if (cur !== pick) jw.setCurrentQuality(pick);
    } catch (e) {}
  }

  function assistPlyr() {
    if (typeof window.Plyr === 'undefined' || typeof document === 'undefined') return;
    var nodes = document.querySelectorAll('.plyr');
    for (var i = 0; i < nodes.length; i++) {
      try {
        var node = nodes[i];
        var player = node.plyr || node.player || null;
        if (!player) continue;
        var q = player.quality;
        if (q && q.levels && q.levels.length > 1 && typeof player.quality === 'object') {
          // Plyr exposes custom quality controls only on some integrations;
          // try setting the lowest suitable option through its API if present.
          var levels = [];
          for (var l = 0; l < q.levels.length; l++) {
            var lv = q.levels[l] || {};
            levels.push({ height: lv.size ? parseInt(lv.size, 10) : (lv.height || 0), bitrate: lv.bitrate || 0 });
          }
          var idx = bestFitIndex(levels);
          var val = q.levels[idx] && (q.levels[idx].value !== undefined ? q.levels[idx].value : idx);
          if (typeof player.quality.set === 'function' && val !== undefined) player.quality.set(val);
        }
      } catch (e) {}
    }
  }

  var assistTimer = null;
  function assistPlayers() {
    if (!state.enabled || !isBrowser) return;
    try { assistVideoJs(); } catch (e) {}
    try { assistJwPlayer(); } catch (e) {}
    try { assistPlyr(); } catch (e) {}
  }

  function assistPlayersSoon() {
    if (!isBrowser || typeof setTimeout !== 'function') return;
    if (assistTimer !== null) { try { clearTimeout(assistTimer); } catch (e) {} assistTimer = null; }
    var delays = [60, 600, 1500, 3000, 6000, 10000];
    var step = 0;
    function tick() {
      assistTimer = null;
      assistPlayers();
      step++;
      if (step < delays.length) {
        assistTimer = setTimeout(tick, Math.max(200, delays[step] - delays[step - 1]));
      }
    }
    assistTimer = setTimeout(tick, delays[0]);
  }

  // ---------- <video> playback watcher (auto player connect) ----------
  var playReports = [];

  function reportPlayback(src, preview) {
    try {
      var key = String(src || '') + (preview ? '#p' : '');
      var now = (typeof Date !== 'undefined' && Date.now) ? Date.now() : 0;
      for (var i = 0; i < playReports.length; i++) {
        if (playReports[i].key === key && (now - playReports[i].t) < 1500) return;
      }
      playReports.push({ key: key, t: now });
      if (playReports.length > 12) playReports.shift();
      reportVideoPlay(src, preview);
    } catch (e) {}
  }

  function examinePlayingVideo(v, src, attempt) {
    try {
      if (!v) { reportPlayback(src, false); return; }
      var preview = false;
      var dur = 0, w = 0, h = 0, cw = 0, ch = 0;
      try { dur = Number(v.duration); } catch (e) {}
      try { w = v.videoWidth || 0; h = v.videoHeight || 0; } catch (e2) {}
      try { cw = v.clientWidth || 0; ch = v.clientHeight || 0; } catch (e3) {}
      // Background / decorative previews: muted+looping, tiny, or very short clips.
      if (v.loop && v.muted) preview = true;
      if (isFinite(dur) && dur > 0 && dur < 15) preview = true;
      if (h > 0 && h < 144 && w > 0 && w < 256) preview = true;
      if (cw > 0 && ch > 0 && (cw < 140 || ch < 80)) preview = true;
      var notReady = (!isFinite(dur) || dur <= 0) && !w && !h;
      if (!preview && notReady && attempt < 4) {
        setTimeout(function () { examinePlayingVideo(v, src, attempt + 1); }, 400);
        return;
      }
      reportPlayback(src, preview);
    } catch (e) {
      reportPlayback(src, false);
    }
  }

  function onDocumentVideoPlay(ev) {
    try {
      var t = ev && ev.target;
      if (!t) return;
      var tag = String(t.tagName || '').toLowerCase();
      if (tag !== 'video') return;
      var src = '';
      try { src = t.currentSrc || t.src || ''; } catch (e) {}
      setTimeout(function () { examinePlayingVideo(t, src, 0); }, 300);
    } catch (e) {}
  }

  function patchVideoWatcher() {
    if (!isBrowser || !document.addEventListener) return;
    if (root.__ONEMBPS_VIDEO_WATCH__) return;
    root.__ONEMBPS_VIDEO_WATCH__ = true;
    try { document.addEventListener('play', onDocumentVideoPlay, true); } catch (e) {}
    try { document.addEventListener('playing', onDocumentVideoPlay, true); } catch (e) {}
  }

  // ---------- install & exports ----------
  var api = {
    state: state,
    setSettings: setSettings,
    filterManifest: filterManifest,
    filterHlsMaster: filterHlsMaster,
    filterDash: filterDash,
    looksLikeManifestUrl: looksLikeManifestUrl,
    looksLikeManifestContentType: looksLikeManifestContentType,
    looksLikeMediaUrl: looksLikeMediaUrl,
    mediaKind: mediaKind,
    parseHlsVariants: parseHlsVariants
  };

  if (isBrowser) {
    if (!window.__ONEMBPS_INSTALLED__) {
      window.__ONEMBPS_INSTALLED__ = true;
      if (typeof window.__ONEMBPS_COUNT__ !== 'number') window.__ONEMBPS_COUNT__ = 0;
      window.__ONEMBPS_VERSION__ = '1.1.1';
      window.__ONEMBPS_SET__ = setSettings;
      setSettings(state.enabled, state.height, state.maxBps);
      try { patchFetch(); } catch (e) {}
      try { patchXhr(); } catch (e) {}
      try { patchVideoWatcher(); } catch (e) {}
      assistPlayersSoon();
    } else if (typeof window.__ONEMBPS_SET__ !== 'function') {
      window.__ONEMBPS_SET__ = setSettings;
    }
  }

  if (typeof module !== 'undefined' && module.exports) {
    module.exports = api;
  }
})();
