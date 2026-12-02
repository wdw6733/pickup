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
    return { state: 'ready', images: images, code: codeText, phone: phone, hint: hint };
  }

  // ---------- pending parcels ----------

  var COMPANY = /(顺丰速运|顺丰|中通快递|中通|圆通速递|圆通|申通快递|申通|韵达快递|韵达|极兔速递|极兔|邮政快递包裹|中国邮政|邮政|EMS|京东快递|京东物流|德邦快递|德邦|百世快递|百世|丹鸟|天天快递|菜鸟速递|菜鸟直送|优速|跨越速运|宅急送|众邮|安能)/;
  var STATION = /(驿站|快递柜|丰巢|代收点|服务站|自提点|菜鸟|门店|超市|便利店|快递点|小站|兔喜|妈妈驿站|快递超市|收发室|快递站|取件点)/;
  var TIME = /((?:\d{4}[-/.年])?\d{1,2}[-/.月]\d{1,2}日?\s*\d{1,2}:\d{2}(?::\d{2})?|(?:今天|昨天|前天|明天)\s*\d{1,2}:\d{2}|已到站\s*\d+\s*天|到站\s*\d+\s*天|\d+\s*天前到站)/;
  var CODE_AFTER = /取[件货]码[\s:：]*([A-Za-z0-9][A-Za-z0-9\-—– ]{0,22}[A-Za-z0-9])/;
  var CODE_LINE = /^(?:[A-Za-z]?\d{1,4}(?:[-—–]\d{1,6}){1,3}|[A-Za-z]{0,2}\d{4,8})$/;

  var tabClicked = null;

  function listRoot(doc) {
    var tab = textElement(doc, '待取件');
    if (!tab) return null;
    var c = tab.parentElement;
    while (c && c !== doc.body) {
      var t = c.textContent || '';
      if (t.indexOf('追踪中') >= 0 && t.indexOf('已签收') >= 0 && c.getBoundingClientRect().height > 110) return c;
      c = c.parentElement;
    }
    return doc.body;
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
    for (var i = 0; i < all.length; i++) {
      var n = all[i], t = text(n);
      if (!t || t.length > 30 || t.indexOf('\n') >= 0 || !STATION.test(t) || /取[件货]码|包裹未显示/.test(t)) continue;
      var dup = false;
      for (var k = 0; k < n.children.length; k++) if (text(n.children[k]) === t) { dup = true; break; }
      if (!dup && shown(n)) out.push(n);
    }
    var roles = root.querySelectorAll('[data-role="station"]');
    for (var j = 0; j < roles.length; j++) out.push(roles[j]);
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

  function cardFor(anchor, root) {
    var card = anchor;
    while (card.parentElement && card.parentElement !== root) {
      var p = card.parentElement, pt = text(p);
      var count = (pt.match(/取[件货]码/g) || []).length;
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
    if (!station) station = stationBefore(titles, card);
    var detail = ls.filter(function (l) {
      return l !== station && l !== code && !/^取[件货]码[\s:：]*$/.test(l) && l.indexOf(code || '\u0000') < 0
        && l !== company && l !== time && l.length <= 60;
    }).slice(0, 2);
    return { station: station, code: code, company: company, time: time, detail: detail };
  }

  function parcels() {
    var doc = document;
    if (!doc.body) return { state: 'loading' };
    if (loginVisible(doc)) return { state: 'login' };
    var pending = textElement(doc, '待取件');
    if (pending && tabClicked !== doc.documentElement) {
      tabClicked = doc.documentElement;
      try { pending.click(); } catch (e) {}
      return { state: 'loading' };
    }
    var root = listRoot(doc);
    if (!root) return { state: 'loading' };
    var all = text(root);
    if (!all.replace(/加载中[.。…]*/g, '').trim()) return { state: 'loading' };

    var anchors = [], walker = doc.createTreeWalker(root, 4), n;
    while ((n = walker.nextNode())) {
      if (/取[件货]码/.test(n.nodeValue) && n.parentElement && shown(n.parentElement)
          && !/包裹未显示|查询取[件货]码/.test(text(n.parentElement.parentElement || n.parentElement))) anchors.push(n.parentElement);
    }
    var cards = [];
    anchors.forEach(function (a) {
      var c = cardFor(a, root);
      if (cards.indexOf(c) < 0 && !cards.some(function (x) { return x.contains(c); })) cards.push(c);
    });
    if (!cards.length) {
      var pk = root.querySelectorAll('[class*="package--"],[class*="parcel--"],[class*="packageItem"]');
      for (var i = 0; i < pk.length; i++) {
        var t = text(pk[i]);
        if (!t || t.indexOf('还有包裹未显示') >= 0 || !shown(pk[i])) continue;
        if (cards.some(function (x) { return x.contains(pk[i]) || pk[i].contains(x); })) continue;
        cards.push(pk[i]);
      }
    }
    var titles = stationTitles(root);
    var items = cards.map(function (c) { return parcelFrom(c, titles); })
      .filter(function (p) { return p.code || p.company || p.station || p.detail.length; });
    if (items.length) return { state: 'ready', items: items.slice(0, 50) };
    if (/暂无|未查到.*包裹|没有.*包裹|空空如也/.test(all)) return { state: 'empty' };
    if (/绑定手机号|添加手机号/.test(all) && all.length < 200) return { state: 'action' };
    return { state: 'unknown' };
  }

  g.PickupExtract = { identity: identity, parcels: parcels, loginVisible: function () { return loginVisible(document); },
    identityReady: function () { var i = codeImage(document); return !!(i && shown(i) && i.complete && i.naturalWidth) && !loginVisible(document); } };
})(window);
