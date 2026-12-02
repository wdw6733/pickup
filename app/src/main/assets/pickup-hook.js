/*
 * 取件 · response capture. Runs at document start (before page scripts) in the
 * hidden official pages only. It keeps the last few mtop JSON responses the
 * official page itself requested, in page memory, so the reader can take the
 * package list from structured data instead of screen text. Nothing is sent
 * anywhere; the app reads the buffer through evaluateJavascript.
 */
(function (g) {
  'use strict';
  if (g.__pickupHook) return;
  var MAX = 40, LIMIT = 400000;
  var hook = g.__pickupHook = { items: [], seq: 0, mutations: 0, started: Date.now() };

  function apiName(url) {
    var s = String(url || '');
    var m = s.match(/\/h5\/(mtop\.[a-z0-9._-]+)\/([0-9.]+)/i) || s.match(/[?&]api=(mtop\.[a-z0-9._-]+)/i);
    if (m) return m[1].toLowerCase();
    if (/mtop/i.test(s)) return 'mtop:' + s.replace(/[?#].*$/, '').slice(-80);
    return '';
  }

  function record(api, data, via) {
    try {
      if (!api || data == null) return;
      var obj = data;
      if (typeof data === 'string') {
        if (data.length > LIMIT) return;
        var t = data.trim();
        var jp = t.match(/^[\w$.]+\(([\s\S]*)\)\s*;?$/);
        if (jp) t = jp[1];
        if (t.charAt(0) !== '{' && t.charAt(0) !== '[') return;
        obj = JSON.parse(t);
      }
      hook.seq++;
      hook.items.push({ api: api, via: via, t: Date.now(), seq: hook.seq, data: obj });
      if (hook.items.length > MAX) hook.items.splice(0, hook.items.length - MAX);
    } catch (e) {}
  }
  hook.record = record;

  // XMLHttpRequest
  try {
    var XO = XMLHttpRequest.prototype.open, XS = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, url) {
      try { this.__pickupApi = apiName(url); } catch (e) {}
      return XO.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function () {
      var x = this;
      if (x.__pickupApi) {
        try {
          x.addEventListener('load', function () {
            try {
              var rt = x.responseType;
              if (!rt || rt === 'text') record(x.__pickupApi, x.responseText, 'xhr');
              else if (rt === 'json') record(x.__pickupApi, x.response, 'xhr');
            } catch (e) {}
          });
        } catch (e) {}
      }
      return XS.apply(this, arguments);
    };
  } catch (e) {}

  // fetch
  try {
    if (g.fetch) {
      var F = g.fetch;
      g.fetch = function (input, init) {
        var url = '';
        try { url = typeof input === 'string' ? input : (input && input.url) || ''; } catch (e) {}
        var api = apiName(url);
        var p = F.apply(this, arguments);
        if (api) {
          try {
            p.then(function (res) {
              try { res.clone().text().then(function (t) { record(api, t, 'fetch'); }, function () {}); } catch (e) {}
            }, function () {});
          } catch (e) {}
        }
        return p;
      };
    }
  } catch (e) {}

  // JSONP (lib-mtop's mtopjsonpN callbacks): wrap the callback when its script is inserted.
  function wrapJsonp(node) {
    try {
      if (!node || node.tagName !== 'SCRIPT') return;
      var src = node.src || node.getAttribute('src') || '';
      var api = apiName(src);
      if (!api) return;
      var m = src.match(/[?&]callback=([\w$]+)/);
      if (!m) return;
      var name = m[1], fn = g[name];
      if (typeof fn !== 'function' || fn.__pickup) return;
      var wrapped = function (data) { record(api, data, 'jsonp'); return fn.apply(this, arguments); };
      wrapped.__pickup = true;
      g[name] = wrapped;
    } catch (e) {}
  }
  try {
    var AC = Node.prototype.appendChild, IB = Node.prototype.insertBefore;
    Node.prototype.appendChild = function (n) { wrapJsonp(n); return AC.apply(this, arguments); };
    Node.prototype.insertBefore = function (n) { wrapJsonp(n); return IB.apply(this, arguments); };
  } catch (e) {}

  // Count DOM changes so the app knows a single-page view re-rendered.
  function observe() {
    try {
      var mo = new MutationObserver(function () { hook.mutations++; });
      mo.observe(document.documentElement || document, { childList: true, subtree: true, characterData: true });
    } catch (e) {}
  }
  if (document.documentElement) observe();
  else document.addEventListener('readystatechange', observe, { once: true });
})(window);
