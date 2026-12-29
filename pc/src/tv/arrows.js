// Runs in the pages of the services: marks what is chosen, and moves the mark with the arrows of the phone.
// It only answers the PC's questions; it sends nothing anywhere and keeps nothing.
(() => {
  if (window.top !== window || window.__redDeck) return;
  const WHAT = 'a[href],button,input:not([type=hidden]),select,textarea,summary,video,[role=button],[role=link],[role=menuitem],[role=tab],[role=option],[role=checkbox],[role=radio],[tabindex]:not([tabindex="-1"])';
  const box = (e) => e.getBoundingClientRect();
  let cur = null, last = null, under = null, ring = null, tapped = 0, bar = 0;

  // How much of it can be seen or scrolled to. What is cut off by a frame that does not scroll cannot be chosen.
  function part(e) {
    const r = box(e);
    if (r.width < 12 || r.height < 12 || e.disabled || e.getAttribute('aria-hidden') === 'true') return 0;
    if (e.checkVisibility && !e.checkVisibility({ opacityProperty: true, visibilityProperty: true, checkOpacity: true, checkVisibilityCSS: true })) return 0;
    let { left, right, top, bottom } = r, free = false;
    for (let p = e.parentElement; p && p !== document.body && p !== document.documentElement; p = p.parentElement) {
      const s = getComputedStyle(p);
      if (s.position === 'fixed') break;
      if (s.overflowX === 'visible' && s.overflowY === 'visible') continue;
      const b = box(p);
      if (/auto|scroll/.test(s.overflowX) && p.scrollWidth > p.clientWidth + 4) { free = true; [left, right] = [b.left, b.right]; }
      else if (s.overflowX !== 'visible') { left = Math.max(left, b.left); right = Math.min(right, b.right); }
      if (/auto|scroll/.test(s.overflowY) && p.scrollHeight > p.clientHeight + 4) [top, bottom] = [b.top, b.bottom];
      else if (s.overflowY !== 'visible') { top = Math.max(top, b.top); bottom = Math.min(bottom, b.bottom); }
      if (right <= left || bottom <= top) return 0;
    }
    if (!free) { left = Math.max(left, 0); right = Math.min(right, innerWidth); }
    return Math.max(0, Math.min(1, (right - left) / r.width)) * Math.max(0, Math.min(1, (bottom - top) / r.height));
  }

  // An open question of the page comes before everything behind it.
  function ground() {
    const d = [...document.querySelectorAll('dialog[open],[role=dialog][aria-modal=true],[role=alertdialog]')].filter((e) => { const r = box(e); return r.width > 40 && r.height > 40 && e.checkVisibility?.({ visibilityProperty: true }) !== false; });
    return d.pop() || document.fullscreenElement || document;
  }

  function all() {
    const g = ground();
    return [...(g.matches?.('video') ? g.parentElement : g).querySelectorAll(WHAT)];
  }

  function best(list, cost) {
    const found = [];
    for (const e of list) {
      if (e === cur || (cur && (cur.contains(e) || e.contains(cur)))) continue;
      const c = cost(box(e), e);
      if (c !== null) found.push([c, e]);
    }
    found.sort((a, b) => a[0] - b[0]);
    for (const [, e] of found.slice(0, 60)) if (part(e) > 0.4) return e;
    return null;
  }

  // Left and right stay in the row, unless there is nothing else in it, as in a menu along the side.
  function next(dir) {
    if (dir === 'up' || dir === 'down') return to(dir);
    return to(dir) || (to(dir === 'left' ? 'right' : 'left') ? null : to(dir, true));
  }

  function to(dir, far) {
    const c = box(cur), side = dir === 'left' || dir === 'right';
    const cx = c.left + c.width / 2, cy = c.top + c.height / 2;
    return best(all(), (r) => {
      if (r.width < 12 || r.height < 12 || r.top > innerHeight * 2.4 || r.bottom < -innerHeight * 1.4) return null;
      const x = r.left + r.width / 2, y = r.top + r.height / 2;
      const ahead = dir === 'right' ? r.left - c.right : dir === 'left' ? c.left - r.right : dir === 'down' ? r.top - c.bottom : c.top - r.bottom;
      const on = dir === 'right' ? x - cx : dir === 'left' ? cx - x : dir === 'down' ? y - cy : cy - y;
      const reach = Math.min(side ? c.width : c.height, side ? r.width : r.height) / 2;
      if (on < 4 || ahead < -reach) return null;
      const aside = side ? Math.max(0, r.top - c.bottom, c.top - r.bottom) : Math.max(0, r.left - c.right, c.left - r.right);
      if (side && !far && Math.min(r.bottom, c.bottom) - Math.max(r.top, c.top) < Math.min(r.height, c.height) * 0.3) return null;
      return Math.max(0, ahead) + aside * (side ? 3 : 0.6) + Math.abs(side ? y - cy : x - cx) * 0.12;
    });
  }

  function first() {
    if (last) return best(all(), (r) => r.bottom < 0 || r.top > innerHeight ? null : Math.hypot(r.left + r.width / 2 - last[0], r.top + r.height / 2 - last[1]));
    // The first large thing with a picture, else whatever comes first.
    const inside = (r) => r.top >= -4 && r.bottom <= innerHeight + r.height * 0.5;
    return best(all(), (r, e) => inside(r) && r.width * r.height > 9000 && r.width < innerWidth * 0.8 && e.querySelector('img,picture') ? r.top * 3 + r.left : null)
      || best(all(), (r) => inside(r) ? r.top * 3 + r.left : null);
  }

  function draw() {
    if (!ring) {
      ring = document.createElement('div');
      ring.setAttribute('aria-hidden', 'true');
      ring.style.cssText = 'position:fixed;left:0;top:0;z-index:2147483647;pointer-events:none;box-sizing:border-box;border:4px solid #fff6f2;border-radius:12px;box-shadow:0 0 0 3px rgba(12,8,9,.8),inset 0 0 0 2px rgba(12,8,9,.45);transition:opacity .15s;will-change:transform;margin:0;padding:0';
    }
    const f = document.fullscreenElement, on = f && !f.matches('video') ? f : document.documentElement;
    if (ring.parentNode !== on) on.append(ring);
    if (cur && !cur.isConnected) cur = null;
    const r = cur && box(cur);
    if (!r || !r.width) { ring.style.opacity = '0'; return; }
    last = [r.left + r.width / 2, r.top + r.height / 2];
    ring.style.opacity = '1';
    ring.style.width = r.width + 14 + 'px';
    ring.style.height = r.height + 14 + 'px';
    ring.style.transform = `translate(${r.left - 7}px,${r.top - 7}px)`;
  }
  // Pages move by themselves, so the mark is kept in its place: closely after a key, now and then otherwise.
  let until = 0;
  const follow = () => { draw(); if (performance.now() < until) requestAnimationFrame(follow); };
  setInterval(() => { if (cur) draw(); }, 250);

  function mark(e) {
    cur = e;
    if (e) {
      const r = box(e), room = innerHeight * 0.12;
      const off = r.top < room || r.bottom > innerHeight - room || r.left < 0 || r.right > innerWidth;
      if (off && !watching()) e.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' });
      if (!e.matches('input,textarea,select')) e.focus({ preventScroll: true });
    }
    until = performance.now() + 700;
    follow();
  }

  const video = () => [...document.querySelectorAll('video')].sort((a, b) => box(b).width * box(b).height - box(a).width * box(a).height)[0];
  // A film fills the screen; a moving picture on top of a long page does not count.
  function watching() {
    const v = video();
    if (!v) return false;
    if (document.fullscreenElement) return true;
    const r = box(v);
    return r.width >= innerWidth * 0.9 && r.height >= innerHeight * 0.75 && document.documentElement.scrollHeight <= innerHeight * 1.2;
  }

  // The pointer, and the browser's own frame, are out of the way until somebody moves the pointer.
  const calm = new CSSStyleSheet();
  calm.replaceSync('*{cursor:none!important}:focus,:focus-visible{outline:none!important}');
  const sheets = () => [...document.adoptedStyleSheets].filter((s) => s !== calm);
  function hide() { if (!document.adoptedStyleSheets.includes(calm)) document.adoptedStyleSheets = [...sheets(), calm]; }
  addEventListener('mousemove', (e) => { if (e.isTrusted && (e.movementX || e.movementY) && performance.now() - tapped > 600 && document.adoptedStyleSheets.includes(calm)) document.adoptedStyleSheets = sheets(); }, { capture: true, passive: true });

  function point(e) {
    const r = box(e), l = Math.max(r.left, 0), t = Math.max(r.top, 0), w = Math.min(r.right, innerWidth) - l, h = Math.min(r.bottom, innerHeight) - t;
    if (w <= 0 || h <= 0) return null;
    for (const [x, y] of [[0.5, 0.5], [0.5, 0.25], [0.25, 0.5], [0.75, 0.75], [0.15, 0.15]]) {
      const p = [l + w * x, t + h * y], at = document.elementFromPoint(p[0], p[1]);
      if (at && (e.contains(at) || at.contains(e))) return p;
    }
    return null;
  }

  let seen = false; // whether the page has drawn anything
  function answer(k) {
    const v = video();
    if (k === 'state') {
      seen ||= performance.getEntriesByName('first-contentful-paint').length > 0;
      const tube = /(^|\.)youtube\.com$/.test(location.hostname) && location.pathname === '/watch';
      return { seen, play: !!v && !v.paused && !v.ended, watch: watching(), title: document.title, fill: tube && !document.fullscreenElement && !!v && v.readyState > 2 && !v.paused };
    }
    if (k === 'play') { if (v) v.paused ? v.play().catch(() => {}) : v.pause(); return { done: true }; }
    tapped = performance.now();
    hide();
    if (k === 'back') {
      if (bar) { bar = 0; mark(null); return { done: true }; }
      if (document.fullscreenElement) { document.exitFullscreen(); return { done: true }; }
      if (ground() !== document) return { done: true, key: 'Escape' };
      cur = null; last = null; draw();
      return {};
    }
    const now = performance.now();
    if (watching() && ground() === (document.fullscreenElement || document)) {
      // While a film runs the arrows are for the film; up and down bring its own buttons, which then can be chosen.
      if (!bar || now - bar > 6000) {
        bar = 0;
        if (cur) mark(null);
        if (k === 'left') return { key: 'ArrowLeft' };
        if (k === 'right') return { key: 'ArrowRight' };
        if (k === 'ok') return { key: ' ' };
        bar = now;
        setTimeout(() => { const e = best(all().filter((e) => !e.matches('video')), (r) => r.bottom > innerHeight * 0.55 ? Math.abs(r.left + r.width / 2 - innerWidth / 2) - r.top : null); if (e && bar) mark(e); }, 350);
        setTimeout(function off() { if (!bar) return; if (performance.now() - bar > 5900) { bar = 0; mark(null); } else setTimeout(off, 500); }, 6000);
        return { hover: [innerWidth / 2 + Math.random() * 20, innerHeight * 0.8] };
      }
      bar = now;
    } else bar = 0;
    const g = ground();
    if (cur && (!cur.isConnected || !box(cur).width)) cur = null;
    if (cur && g !== document && !g.contains(cur)) { under = cur; cur = last = null; } // a question came up over it
    if (!cur && under && g === document) { if (under.isConnected && box(under).width) cur = under; under = null; }
    if (k === 'ok') {
      if (!cur) { mark(first()); return {}; }
      const p = point(cur);
      if (p) return { tap: p };
      cur.click();
      return {};
    }
    const to = cur ? next(k) : first();
    if (to) mark(to);
    // An empty page is still loading and stays where it is.
    else if ((cur || last) && (k === 'down' || k === 'up')) { (document.scrollingElement || document.body).scrollBy({ top: innerHeight * (k === 'down' ? 0.6 : -0.6), behavior: 'smooth' }); until = now + 900; follow(); }
    if (bar && cur) { const r = box(cur); return { hover: [r.left + r.width / 2, r.top + r.height / 2] }; }
    return {};
  }
  Object.defineProperty(window, '__redDeck', { value: (k) => { try { return answer(k); } catch (e) { return { error: String(e) }; } } });
})();
