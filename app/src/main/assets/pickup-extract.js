/*
 * 取件 · official page reader.
 * Login / readiness detection adapted from HandyCode official-identity.js and
 * cainiao-layout.js (MIT, Copyright (c) 2026 HandyCode contributors).
 *
 * Reads only what the official page already shows. Nothing is generated,
 * stored or sent anywhere: values are returned to the app for display only.
 */
(function (g) {
  'use strict';
  if (g.PickupExtract) return;

  var AUTH_HOST = /(^|\.)(taobao|tmall|alipay|cainiao|alibaba)\.com$/i;

  function isAuthUrl(raw, base) {
    try {
      var url = new URL(raw, base);
      if (!AUTH_HOST.test(url.hostname)) return false;
      return /^(login|passport|aq|sec)\./i.test(url.hostname)
        || /(^|\/)(login|punish|verify|baxia)(\.|\/|_|-|$)/i.test(url.pathname);
    } catch (e) { return false; }
  }

  function shown(node) {
    if (!node || !node.getClientRects || !node.getClientRects().length) return false;
    for (var n = node; n && n.nodeType === 1; n = n.parentElement) {
      var s = getComputedStyle(n);
      if (s.display === 'none' || s.visibility === 'hidden' || s.opacity === '0') return false;
    }
    return true;
  }

  function authFrameVisible(doc) {
    var frames = doc.querySelectorAll('iframe');
    for (var i = 0; i < frames.length; i++) {
      var f = frames[i];
      if (!shown(f)) continue;
      var r = f.getBoundingClientRect();
      if (r.width <= 0 || r.height <= 0) continue;
      var raw = f.getAttribute('src') || '';
      if (!raw || raw === 'about:blank') {
        if (r.width >= innerWidth * 0.8 && r.height >= innerHeight * 0.5) return true;
        continue;
      }
      if (isAuthUrl(raw, doc.baseURI)) return true;
    }
    return false;
  }

  function loginVisible(doc) {
    if (authFrameVisible(doc)) return true;
    if (isAuthUrl(location.href)) return true;
    var controls = doc.querySelectorAll('input,textarea');
    for (var i = 0; i < controls.length; i++) {
      var t = (controls[i].type || '').toLowerCase();
      if (/^(hidden|checkbox|radio|button|submit|reset|image|range|search)$/.test(t)) continue;
      if (/^(tel|password|number)$/.test(t) && shown(controls[i])) return true;
    }
    return false;
  }

  function text(node) {
    return node ? (node.innerText || node.textContent || '').replace(/[ \t\u00a0]+/g, ' ').trim() : '';
  }

  function textElement(doc, label) {
    var w = doc.createTreeWalker(doc.body, 4), n;
    while ((n = w.nextNode())) if (n.nodeValue.trim() === label) return n.parentElement;
    return null;
  }

  // ---------- identity code ----------

  var recoverState = { since: 0, last: 0, count: 0, doc: null };

  function identityRoot(doc) {
    return doc.querySelector('[class*="wraper--q4Mag5Cd"]') || doc.querySelector('[class*="identity--"]')
      || (doc.getElementById('auth-code-id') && doc.getElementById('root')) || null;
  }

  function codeImage(doc) {
    return doc.querySelector('img[class*="width-origin--"],img[class*="width-rotate--"]')
      || doc.getElementById('auth-code-id');
  }

  function refreshControl(root) {
    var bar = root && root.querySelector('[class*="refresh--"]');
    if (!bar) return null;
    var nodes = bar.querySelectorAll('button,[role="button"],span,div');
    for (var i = 0; i < nodes.length; i++) {
      if (nodes[i].textContent.trim() !== '刷新' || !shown(nodes[i])) continue;
      var b = nodes[i].closest('button,[role="button"]') || nodes[i];
      if (!b.disabled && b.getAttribute('aria-disabled') !== 'true') return b;
    }
    return null;
  }

  // Press the page's own 刷新 control when the code did not appear (max 3 times).
  function recover(doc) {
    var now = Date.now();
    if (recoverState.doc !== doc) recoverState = { since: now, last: 0, count: 0, doc: doc };
    var button = refreshControl(identityRoot(doc));
    if (!button || recoverState.count >= 3) return;
    if (now - recoverState.since < 1500 || now - recoverState.last < 6000) return;
    recoverState.last = now; recoverState.count++;
    button.click();
  }

  var imageCache = {};
  function imageData(img) {
    var src = img.currentSrc || img.src || '';
    if (/^data:image\/(png|jpe?g|gif|webp);base64,/i.test(src)) return src;
    if (imageCache[src]) return imageCache[src];
    try {
      var c = document.createElement('canvas');
      c.width = img.naturalWidth; c.height = img.naturalHeight;
      var ctx = c.getContext('2d');
      ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height);
      ctx.drawImage(img, 0, 0);
      var data = c.toDataURL('image/png');
      imageCache = {}; imageCache[src] = data;
      return data;
    } catch (e) {
      return null;
    }
  }

  function describe(img) {
    var src = img.currentSrc || img.src || '';
    var data = imageData(img);
    return { key: src.length + ':' + src.slice(-80), data: data, src: data ? '' : src,
      w: img.naturalWidth, h: img.naturalHeight };
  }

  function identity(knownKeys) {
    var doc = document;
    if (!doc.body) return { state: 'loading' };
    if (loginVisible(doc)) return { state: 'login' };
    if (shown(doc.querySelector('[class*="modal-auth-auth-modal-body-"]'))) return { state: 'action' };
    var img = codeImage(doc);
    if (!img || !shown(img) || !img.complete || !img.naturalWidth) {
      if (shown(doc.querySelector('[class^="bind-phone-root-"]'))) return { state: 'action' };
      recover(doc);
      return { state: 'loading' };
    }
    var root = identityRoot(doc) || doc.body;
    var images = [describe(img)];
    // A second official square code (QR) shown in the same card, if any.
    var others = root.querySelectorAll('img,canvas');
    for (var i = 0; i < others.length && images.length < 2; i++) {
      var o = others[i];
      if (o === img || !shown(o)) continue;
      if (o.tagName === 'CANVAS') {
        if (o.width >= 120 && Math.abs(o.width - o.height) < o.width * 0.1) {
          try { var d = o.toDataURL('image/png'); images.push({ key: 'c' + d.length + d.slice(-40), data: d, src: '', w: o.width, h: o.height }); } catch (e) {}
        }
      } else if (o.complete && o.naturalWidth >= 120 && Math.abs(o.naturalWidth - o.naturalHeight) < o.naturalWidth * 0.1) {
        var r = o.getBoundingClientRect();
        if (r.width >= 80) images.push(describe(o));
      }
    }
    var known = knownKeys || [];
    images.forEach(function (im) { if (known.indexOf(im.key) >= 0) { im.data = null; im.src = ''; im.same = true; } });

    var codeNode = root.querySelector('[class*="code--"]');
    var codeText = text(codeNode).replace(/\s+/g, ' ');
    if (!/^[0-9A-Za-z][0-9A-Za-z -]{3,38}$/.test(codeText)) codeText = '';
    var all = text(doc.body);
    var phone = (all.match(/1\d{2}[*＊•]{4}\d{4}/) || [''])[0];
    var hint = (all.match(/\d+\s*(?:分钟|秒)后自动刷新/) || [''])[0];
    var mp = mtopPackages();
    return { state: 'ready', images: images, code: codeText, phone: phone, hint: hint,
      mtop: (mp.pending.length || mp.signed.length || mp.count != null) ? mp : null };
  }

  // ---------- packages from captured mtop JSON (preferred) ----------

  var K_CODE = /^(?:pick_?up_?code|pickup_?code|pick_?code|take_?code|get_?code|fetch_?code|collect_?code|shelf_?code|pick_?up_?no|take_?no|code_?no|pickupCodeDesc|pickUpCodeDesc|qjm)$/i;
  var K_CODE_LOOSE = /(?:pick|take|fetch|collect|qu).{0,6}code/i;
  var K_STATION = /(?:station|site|post|cabinet|stage|point|outlet|store).{0,8}(?:name|alias|title|desc)|^(?:stationName|siteName|stationShortName)$/i;
  var K_COMPANY = /^(?:cp|company|express|logistics_?company|courier|carrier|partner|tp)_?(?:name|short_?name|desc|title)$|^cpShortName$|^companyName$|^expressName$/i;
  var K_MAIL = /mail_?no|waybill|logistics_?no|tracking_?no|express_?no|package_?no|^mailNo$/i;
  var K_STATUS = /status|state|stage/i;
  var K_TIME = /time|date|gmt/i;
  var K_TITLE = /^(?:item_?title|goods_?name|item_?name|title|package_?desc|desc|sub_?title|remark|tip|tips)$/i;
  var K_COUNT = /^(?:wait|to|un|not|pending|dqj|daiqu|need)_?(?:pick|take|collect|get|qu|fetch).{0,12}(?:count|num|number|cnt|size|total)?$|^(?:wait|pending|dqj).{0,10}(?:count|num|cnt|total)$/i;
  var PENDING_WORDS = /待取|待取件|待领取|待提|已到站|到站|已入库|入柜|请取件|请凭|取件码|未取/;
  var SIGNED_WORDS = /已签收|签收|已取出|已取件|已领取|已完成/;

  function str(v) { return (typeof v === 'string' || typeof v === 'number') ? String(v).trim() : ''; }

  function fmtTime(v, key) {
    if (typeof v === 'number' && v > 1e12 && v < 4e12) {
      var d = new Date(v);
      return (d.getMonth() + 1) + '-' + d.getDate() + ' ' + ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2);
    }
    var s = str(v);
    if (/^\d{13}$/.test(s)) return fmtTime(Number(s), key);
    if (/\d{1,2}[-/.:月]\d{1,2}/.test(s) && s.length <= 30) return s;
    return '';
  }

  function pkgFrom(o) {
    var p = { code: '', station: '', company: '', time: '', mail: '', status: '', detail: [] }, score = 0, words = [];
    for (var k in o) {
      if (!Object.prototype.hasOwnProperty.call(o, k)) continue;
      var v = o[k], s = str(v);
      if (typeof v === 'string' && s && s.length <= 80) words.push(s);
      if (!s) continue;
      if (!p.code && (K_CODE.test(k) || (K_CODE_LOOSE.test(k) && !/auth|identity|qr|bar|verify|sms|area|zip|post_?code|city|prov/i.test(k)))
          && /^[A-Za-z0-9][A-Za-z0-9\- ]{0,22}$/.test(s)) { p.code = s; score += 2; }
      else if (!p.station && K_STATION.test(k) && s.length <= 40 && !/^\d+$/.test(s)) { p.station = s; score++; }
      else if (!p.company && K_COMPANY.test(k) && s.length <= 20 && !/^\d+$/.test(s)) { p.company = s; score++; }
      else if (!p.mail && K_MAIL.test(k) && /^[A-Za-z0-9]{6,40}$/.test(s)) { p.mail = s; score++; }
      else if (!p.time && K_TIME.test(k)) { var t = fmtTime(v, k); if (t) p.time = t; }
      else if (K_STATUS.test(k) && typeof v === 'string' && s.length <= 20 && /[\u4e00-\u9fa5]/.test(s)) { if (!p.status) p.status = s; }
      else if (K_TITLE.test(k) && s.length <= 60 && /[\u4e00-\u9fa5]/.test(s) && p.detail.length < 2) p.detail.push(s);
    }
    if (score < 2 || !(p.code || p.mail || p.station)) return null;
    var hay = [p.status].concat(words).join(' ');
    var signed = SIGNED_WORDS.test(p.status) || (!PENDING_WORDS.test(p.status) && SIGNED_WORDS.test(hay) && !/待取|待领取/.test(hay));
    p.kind = signed ? 'signed' : ((p.code || PENDING_WORDS.test(hay)) ? 'pending' : 'unknown');
    if (p.status && p.detail.indexOf(p.status) < 0) p.detail.unshift(p.status);
    p.detail = p.detail.slice(0, 2);
    return p;
  }

  function walk(node, depth, out) {
    if (!node || depth > 9 || out.visited > 6000) return;
    out.visited++;
    if (Array.isArray(node)) { for (var i = 0; i < node.length && i < 200; i++) walk(node[i], depth + 1, out); return; }
    if (typeof node !== 'object') return;
    var p = pkgFrom(node);
    if (p) out.pkgs.push(p);
    for (var k in node) {
      if (!Object.prototype.hasOwnProperty.call(node, k)) continue;
      var v = node[k];
      if (typeof v === 'number' && K_COUNT.test(k) && v >= 0 && v < 1000 && out.count == null) { out.count = v; out.countKey = k; }
      else if (typeof v === 'string' && /^\d{1,3}$/.test(v) && K_COUNT.test(k) && out.count == null) { out.count = Number(v); out.countKey = k; }
      if (v && typeof v === 'object') walk(v, depth + 1, out);
    }
  }

  function mtopPackages() {
    var hook = g.__pickupHook, res = { pending: [], signed: [], count: null, apis: [], sessionExpired: false };
    if (!hook || !hook.items.length) return res;
    var seen = {};
    // Newest response wins for each api.
    for (var i = hook.items.length - 1; i >= 0; i--) {
      var it = hook.items[i];
      if (seen[it.api]) continue;
      seen[it.api] = true;
      var d = it.data || {};
      var ret = (d.ret && d.ret.join) ? d.ret.join(';') : '';
      if (/SESSION_EXPIRED|FAIL_SYS_TOKEN|NOT_LOGIN|SID_INVALID/i.test(ret)) { res.sessionExpired = true; continue; }
      var out = { pkgs: [], count: null, visited: 0 };
      walk(d.data !== undefined ? d.data : d, 0, out);
      if (out.pkgs.length || out.count != null) res.apis.push(it.api);
      if (out.count != null && res.count == null) { res.count = out.count; res.countKey = out.countKey; res.countApi = it.api; }
      out.pkgs.forEach(function (p) {
        var id = p.mail || (p.code + '|' + p.station + '|' + p.company);
        if (seen['#' + id]) return;
        seen['#' + id] = true;
        if (p.kind === 'pending') res.pending.push(p);
        else if (p.kind === 'signed') res.signed.push(p);
      });
    }
    res.pending = res.pending.slice(0, 50);
    res.signed = res.signed.slice(0, 20);
    return res;
  }

  // ---------- packages from page text (fallback) ----------

  var COMPANY = /(顺丰速运|顺丰|中通快递|中通|圆通速递|圆通|申通快递|申通|韵达快递|韵达|极兔速递|极兔|邮政快递包裹|中国邮政|邮政|EMS|京东快递|京东物流|德邦快递|德邦|百世快递|百世|丹鸟|天天快递|菜鸟速递|菜鸟直送|优速|跨越速运|宅急送|众邮|安能)/;
  var STATION = /(驿站|快递柜|丰巢|代收点|服务站|自提点|菜鸟|门店|超市|便利店|快递点|小站|兔喜|妈妈驿站|快递超市|收发室|快递站|取件点)/;
  var TIME = /((?:\d{4}[-/.年])?\d{1,2}[-/.月]\d{1,2}日?\s*\d{1,2}:\d{2}(?::\d{2})?|(?:今天|昨天|前天|明天)\s*\d{1,2}:\d{2}|已到站\s*\d+\s*天|到站\s*\d+\s*天|\d+\s*天前到站)/;
  var CODE_AFTER = /取[件货]码[\s:：]*([A-Za-z0-9][A-Za-z0-9\-—– ]{0,22}[A-Za-z0-9])/;
  var CODE_LINE = /^(?:[A-Za-z]?\d{1,4}(?:[-—–]\d{1,6}){1,3}|[A-Za-z]{0,2}\d{4,8})$/;

  function statusTabs(doc) {
    var c = textElement(doc, '待取件');
    while (c && c !== doc.body) {
      var t = c.textContent || '';
      if (t.length < 120 && t.indexOf('已签收') >= 0 && (t.indexOf('追踪中') >= 0 || t.indexOf('已退回') >= 0)) return c;
      c = c.parentElement;
    }
    return null;
  }

  function tabElement(doc, label) {
    var tabs = statusTabs(doc);
    var w = doc.createTreeWalker(tabs || doc.body, 4), n;
    while ((n = w.nextNode())) if (n.nodeValue.trim() === label) return n.parentElement;
    return null;
  }

  function listRoot(doc) {
    var tab = textElement(doc, '待取件');
    if (!tab) return null;
    var c = tab.parentElement;
    while (c && c !== doc.body) {
      var t = c.textContent || '';
      if (t.indexOf('已签收') >= 0 && (t.indexOf('追踪中') >= 0 || t.indexOf('已退回') >= 0) && c.getBoundingClientRect().height > 110) return c;
      c = c.parentElement;
    }
    return doc.body;
  }

  /** Pending count shown on the official tab, e.g. "待取件 0" / "待取件(2)" / "待取件·1"; null when not shown. */
  function tabCount(doc) {
    var tabs = statusTabs(doc);
    var t = tabs ? text(tabs).replace(/\s+/g, ' ') : '';
    var m = t.match(/待取件\s*[(（·:：]?\s*(\d{1,3})/);
    if (m) return Number(m[1]);
    var all = text(doc.body).replace(/\s+/g, ' ');
    m = all.match(/待取件\s*[(（·:：]\s*(\d{1,3})/) || all.match(/(\d{1,3})\s*个包裹待取/) || all.match(/待取[件包裹]*\s*(\d{1,3})\s*个/);
    return m ? Number(m[1]) : null;
  }

  function emptyShown(doc, root) {
    var e = (root || doc).querySelector('[class^="empty--"],[class*=" empty--"],[class*="Empty--"],[class*="empty-"]');
    if (e && shown(e)) return true;
    var all = text(root || doc.body);
    return /暂无(?:待取)?(?:包裹|快递|件)|暂无数据|没有(?:待取)?(?:包裹|快递)|未查[到询]到.{0,6}包裹|空空如也|还没有包裹/.test(all);
  }

  function isNoise(t) {
    return /^(添加包裹|绑定手机号|查看地址|求助|看包裹|好友代取|查看详情|复制|导航|联系驿站|更多|待取件|追踪中|已签收|已退回|全部|\d+)$/.test(t);
  }

  function lines(node) {
    return text(node).split(/\n+/).map(function (s) { return s.trim(); })
      .filter(function (s) { return s && !isNoise(s); });
  }

  function stationTitles(root) {
    var out = [], all = root.querySelectorAll('div,span,p,h1,h2,h3,h4,strong,b');
    for (var i = 0; i < all.length && i < 3000; i++) {
      var n = all[i], t = text(n);
      if (!t || t.length > 30 || t.indexOf('\n') >= 0 || !STATION.test(t) || /取[件货]码|包裹未显示/.test(t)) continue;
      var dup = false;
      for (var k = 0; k < n.children.length; k++) if (text(n.children[k]) === t) { dup = true; break; }
      if (!dup && shown(n)) out.push(n);
    }
    return out;
  }

  function stationBefore(titles, node) {
    var best = '';
    for (var i = 0; i < titles.length; i++) {
      var t = titles[i];
      if (t.contains(node) || node.contains(t)) continue;
      if (t.compareDocumentPosition(node) & 4) { var s = lines(t)[0] || ''; if (s && s.length <= 30) best = s; }
    }
    return best;
  }

  function cardFor(anchor, root, marker) {
    var card = anchor;
    while (card.parentElement && card.parentElement !== root) {
      var p = card.parentElement, pt = text(p);
      var count = (pt.match(marker) || []).length;
      if (count > 1 || pt.length > 400) break;
      card = p;
    }
    return card;
  }

  function parcelFrom(card, titles) {
    var ls = lines(card).filter(function (s) { return s.indexOf('还有包裹未显示') < 0; });
    var joined = ls.join('\n');
    var code = '';
    var m = joined.replace(/\n/g, ' ').match(CODE_AFTER);
    if (m) code = m[1].trim();
    if (!code) for (var i = 0; i < ls.length; i++) if (CODE_LINE.test(ls[i])) { code = ls[i]; break; }
    var company = (joined.match(COMPANY) || [''])[0];
    var time = (joined.match(TIME) || [''])[0];
    var station = '';
    for (var s = 0; s < ls.length; s++) if (STATION.test(ls[s]) && ls[s].length <= 30 && !/取[件货]码/.test(ls[s])) { station = ls[s]; break; }
    if (!station && titles) station = stationBefore(titles, card);
    var detail = ls.filter(function (l) {
      return l !== station && l !== code && !/^取[件货]码[\s:：]*$/.test(l) && l.indexOf(code || '\u0000') < 0
        && l !== company && l !== time && l.length <= 60;
    }).slice(0, 2);
    return { station: station, code: code, company: company, time: time, detail: detail };
  }

  function cardsBy(root, marker, exclude) {
    var anchors = [], walker = document.createTreeWalker(root, 4), n;
    while ((n = walker.nextNode())) {
      var el = n.parentElement;
      if (!el || !marker.test(n.nodeValue) || (exclude && exclude.contains(el)) || !shown(el)) continue;
      if (/包裹未显示|查询取[件货]码/.test(text(el.parentElement || el))) continue;
      anchors.push(el);
    }
    var cards = [];
    anchors.forEach(function (a) {
      var c = cardFor(a, root, new RegExp(marker.source, 'g'));
      if (cards.indexOf(c) < 0 && !cards.some(function (x) { return x.contains(c); })) cards.push(c);
    });
    return cards;
  }

  function domPending(doc, root) {
    var cards = cardsBy(root, /取[件货]码/, statusTabs(doc));
    if (!cards.length) {
      var pk = root.querySelectorAll('[class*="package--"],[class*="parcel--"],[class*="packageItem"]');
      for (var i = 0; i < pk.length; i++) {
        var t = text(pk[i]);
        if (!t || t.indexOf('还有包裹未显示') >= 0 || /签收|已取出/.test(t) || !shown(pk[i])) continue;
        if (cards.some(function (x) { return x.contains(pk[i]) || pk[i].contains(x); })) continue;
        cards.push(pk[i]);
      }
    }
    var titles = stationTitles(root);
    return cards.map(function (c) { return parcelFrom(c, titles); })
      .filter(function (p) { return p.code || p.company || p.station || p.detail.length; }).slice(0, 50);
  }

  function domSigned(doc, root) {
    var cards = cardsBy(root, /签收|已取出/, statusTabs(doc));
    return cards.map(function (c) {
      var p = parcelFrom(c, null);
      var ls = lines(c).filter(function (l) { return l.length <= 60; });
      p.detail = ls.filter(function (l) { return l !== p.company && l !== p.time; }).slice(0, 3);
      p.code = '';
      return p;
    }).filter(function (p) { return p.company || p.detail.length; }).slice(0, 20);
  }

  // Per-document reading sequence: 待取件 tab → read → 已签收 tab → read → back to 待取件.
  var flow = { doc: null };

  function parcels() {
    var r = readParcels();
    flow.last = r.state + (r.source ? '/' + r.source : '');
    return r;
  }

  function readParcels() {
    var doc = document;
    if (!doc.body) return { state: 'loading' };
    var now = Date.now();
    if (flow.doc !== doc.documentElement) flow = { doc: doc.documentElement, step: 'start', at: now, pending: null, signed: null, signedAt: 0 };
    var mp = mtopPackages();
    // The package page has its own phone inputs (add / bind phone), so only an auth page or frame means signed out.
    if (authFrameVisible(doc) || isAuthUrl(location.href) || mp.sessionExpired) return { state: 'login' };

    var root = listRoot(doc);
    var count = root ? tabCount(doc) : null;
    var ready = root && text(root).replace(/加载中[.。…]*/g, '').trim().length > 0;

    if (flow.step === 'start' && root) {
      var p = tabElement(doc, '待取件');
      if (p) { try { p.click(); } catch (e) {} }
      flow.step = 'pending'; flow.at = now;
      return { state: 'loading', mtop: mp };
    }

    if (root && ready && (flow.step === 'pending' || flow.step === 'live') && now - flow.at > 700) {
      var items = domPending(doc, root);
      var empty = !items.length && (count === 0 || emptyShown(doc, root));
      if (items.length || empty || now - flow.at > 5000) {
        flow.pending = { items: items, empty: empty, count: count };
        if (flow.step === 'pending') {
          var s = tabElement(doc, '已签收');
          if (s) { try { s.click(); } catch (e) {} flow.step = 'signed'; flow.at = now; }
          else flow.step = 'live';
        }
      }
    } else if (flow.step === 'signed' && now - flow.at > 1500) {
      if (root) flow.signed = domSigned(doc, root);
      var back = tabElement(doc, '待取件');
      if (back) { try { back.click(); } catch (e) {} }
      flow.step = 'live'; flow.at = now;
    }

    var pend = flow.pending;
    var signedDom = flow.signed || [];
    // Prefer structured data captured from the official page's own requests.
    if (mp.pending.length) {
      return { state: 'ready', source: 'json', items: mp.pending, signed: mp.signed.length ? mp.signed : signedDom, count: mp.pending.length, apis: mp.apis };
    }
    if (pend && pend.items.length) {
      return { state: 'ready', source: 'dom', items: pend.items, signed: mp.signed.length ? mp.signed : signedDom, count: pend.items.length, apis: mp.apis };
    }
    var zero = (pend && pend.empty) || (pend && pend.count === 0) || (!pend && count === 0) || (mp.count === 0 && !mp.pending.length);
    if (zero) {
      return { state: 'empty', source: (mp.count === 0 ? 'json' : 'dom'), items: [], signed: mp.signed.length ? mp.signed : signedDom, count: 0, apis: mp.apis,
        settled: flow.step === 'live' };
    }
    if (root && ready && /绑定手机号|添加手机号/.test(text(root)) && text(root).length < 200) return { state: 'action' };
    if (pend && !pend.items.length) return { state: 'unknown', count: pend.count, apis: mp.apis };
    return { state: 'loading', hasRoot: !!root, count: count, apis: mp.apis };
  }

  // ---------- diagnostics (masked) ----------

  var DROP_KEY = /token|cookie|sign|^sid$|session|ticket|umid|csrf|secret|password|nick|^uid$|user_?id|havana|^x5|^t$|^_m_h5|ua$|wua|^ttid$|device|imei|imsi|utdid|address|addr|receiver_?name|real_?name|id_?card|avatar|lng|lat/i;
  var CODE_KEY = /auth_?code|identity|qr_?code|bar_?code|code_?url|dynamic_?code/i;

  function maskText(s) {
    return String(s)
      .replace(/(^|[^\d])1\d{6}(\d{4})(?!\d)/g, function (m, a, b) { return a + '*******' + b; })
      .replace(/\b([A-Z]{2,4})[A-Z0-9]{8,}\b/g, '$1********')
      .replace(/data:image\/[^"'\s]{0,30}[^"'\s]*/g, 'data:image…');
  }

  function cleanJson(v, depth) {
    if (depth > 8) return '…';
    if (Array.isArray(v)) return v.slice(0, 8).map(function (x) { return cleanJson(x, depth + 1); });
    if (v && typeof v === 'object') {
      var o = {};
      for (var k in v) {
        if (!Object.prototype.hasOwnProperty.call(v, k)) continue;
        if (DROP_KEY.test(k)) { o[k] = '[removed]'; continue; }
        if (CODE_KEY.test(k) && typeof v[k] !== 'object') { o[k] = '[masked]'; continue; }
        o[k] = cleanJson(v[k], depth + 1);
      }
      return o;
    }
    if (typeof v === 'string') return maskText(v.length > 200 ? v.slice(0, 200) + '…' : v);
    return v;
  }

  function cleanUrl(u) {
    try { var x = new URL(u); return x.origin + x.pathname + (x.search ? ' ?' + Array.from(x.searchParams.keys()).join(',') : '') + (x.hash ? ' ' + x.hash.slice(0, 40) : ''); }
    catch (e) { return ''; }
  }

  function diag() {
    var hook = g.__pickupHook;
    var apis = (hook ? hook.items : []).slice(-15).map(function (it) {
      var j = '';
      try { j = JSON.stringify(cleanJson(it.data, 0)); } catch (e) { j = '(unserializable)'; }
      if (j.length > 2500) j = j.slice(0, 2500) + '…';
      return { api: it.api, via: it.via, ago: Math.round((Date.now() - it.t) / 1000) + 's', json: j };
    });
    var body = document.body ? text(document.body) : '';
    var mp = mtopPackages();
    return {
      url: cleanUrl(location.href), title: document.title || '', readyState: document.readyState,
      hook: !!hook, mutations: hook ? hook.mutations : 0, captured: hook ? hook.seq : 0,
      tabs: (function () { var t = statusTabs(document); return t ? maskText(text(t).replace(/\s+/g, ' ')) : ''; })(),
      tabCount: document.body ? tabCount(document) : null, flowStep: flow.step || '',
      jsonPackages: { pending: mp.pending.length, signed: mp.signed.length, count: mp.count, countKey: mp.countKey || '', apis: mp.apis },
      parcelsState: flow.last || '',
      apis: apis,
      text: maskText(body.replace(/\n{2,}/g, '\n').slice(0, 4000))
    };
  }

  g.PickupExtract = { identity: identity, parcels: parcels, diag: diag, mtopPackages: mtopPackages,
    loginVisible: function () { return loginVisible(document); },
    identityReady: function () { var i = codeImage(document); return !!(i && shown(i) && i.complete && i.naturalWidth) && !loginVisible(document); } };
})(window);
