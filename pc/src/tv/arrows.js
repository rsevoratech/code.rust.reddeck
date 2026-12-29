// Runs in the pages of the services: marks what is chosen, and moves the mark with the arrows of the phone.
// It only answers the PC's questions; it sends nothing anywhere and keeps nothing.
(() => {
  if (window.top !== window || window.__redDeck) return;
  const WHAT = 'a[href],button,input:not([type=hidden]),select,textarea,summary,video,[role=button],[role=link],[role=menuitem],[role=tab],[role=option],[role=checkbox],[role=radio],[tabindex]:not([tabindex="-1"])';
  const box = (e) => e.getBoundingClientRect();
  const PIC = 'img,picture,[style*="background-image"]';
  let cur = null, last = null, under = null, where = null, ring = null, tapped = 0, bar = 0;

  const drawn = (e) => !e.checkVisibility || e.checkVisibility({ opacityProperty: true, visibilityProperty: true, checkOpacity: true, checkVisibilityCSS: true });

  // How much of it can be seen or scrolled to. What is cut off by a frame that does not scroll cannot be chosen.
  function part(e) {
    const r = box(e);
    if (r.width < 12 || r.height < 12 || e.disabled || (e.getAttribute('aria-hidden') === 'true' && !(e.matches('a') && e.querySelector(PIC))) || !drawn(e)) return 0;
    let { left, right, top, bottom } = r, free = false, fixed = false, rolls = false;
    for (let p = e.parentElement; p && p !== document.body && p !== document.documentElement; p = p.parentElement) {
      const s = getComputedStyle(p);
      if (s.position === 'fixed') { fixed = true; break; }
      if (s.overflowX === 'visible' && s.overflowY === 'visible') continue;
      const b = box(p);
      if (/auto|scroll/.test(s.overflowX) && p.scrollWidth > p.clientWidth + 4) { free = true; [left, right] = [b.left, b.right]; }
      else if (s.overflowX !== 'visible') { left = Math.max(left, b.left); right = Math.min(right, b.right); }
      if (/auto|scroll/.test(s.overflowY) && p.scrollHeight > p.clientHeight + 4) { rolls = true; [top, bottom] = [b.top, b.bottom]; }
      else if (s.overflowY !== 'visible') { top = Math.max(top, b.top); bottom = Math.min(bottom, b.bottom); }
      if (right <= left || bottom <= top) return 0;
    }
    // Above the page, where nothing scrolls to: "Skip navigation", which only comes when it has the focus.
    if (!rolls && r.bottom + (fixed ? 0 : scrollY) <= 0) return 0;
    if (!free) { left = Math.max(left, 0); right = Math.min(right, innerWidth); }
    return Math.max(0, Math.min(1, (right - left) / r.width)) * Math.max(0, Math.min(1, (bottom - top) / r.height));
  }

  // An open question of the page comes before everything behind it.
  let floor = null, asked = -1; // one answer serves a whole key
  function ground() {
    if (performance.now() - asked < 60) return floor;
    floor = open();
    asked = performance.now();
    return floor;
  }

  function open() {
    const d = [...document.querySelectorAll('dialog[open],[role=dialog][aria-modal=true],[role=alertdialog]')].filter((e) => { const r = box(e); return r.width > 40 && r.height > 40 && e.checkVisibility?.({ visibilityProperty: true }) !== false; });
    return d.pop() || document.fullscreenElement || cover() || document;
  }

  // Not every page says that a window is open (Hotstar does not). What lies fixed over the whole screen, at both sides and
  // in the middle, is one. The film itself is not.
  function cover() {
    let f = null;
    for (const x of [0.5, 0.04, 0.96]) {
      let top = null;
      for (let p = document.elementFromPoint(innerWidth * x, innerHeight * 0.5); p && p !== document.body && p !== document.documentElement; p = p.parentElement) {
        if (huge(p) && getComputedStyle(p).position === 'fixed') top = p;
      }
      if (!top || (f && f !== top)) return null;
      f = top;
    }
    return (watching() && f.contains(video())) || ![...f.querySelectorAll(WHAT)].some((e) => !huge(e) && box(e).width > 12 && drawn(e)) ? null : f;
  }

  const huge = (e) => { const r = box(e); return r.width >= innerWidth * 0.9 && r.height >= innerHeight * 0.9; };
  // What an element belongs to that can be chosen. Frames around a whole page may call themselves buttons; they do not count.
  function holder(e) {
    let h = e.closest(WHAT);
    while (h && huge(h)) h = h.parentElement?.closest(WHAT);
    return h;
  }

  let list = [], listed = -1;
  function all() {
    if (performance.now() - listed < 60) return list;
    list = choices();
    listed = performance.now();
    return list;
  }

  function choices() {
    const g = ground();
    const at = g.matches?.('video') ? g.parentElement : g, known = [...at.querySelectorAll(WHAT)].filter((e) => e.matches('video') || !huge(e));
    // While a film runs its buttons are all there is to choose.
    return bar ? known : [...single(known), ...loose(at)];
  }

  const large = (r) => r.width >= 90 && r.height >= 60;
  // The buttons at the ends of a row. They are pressed for the user when the row has to move on.
  const slides = (e) => e.matches('button,[role=button]') && /next|prev|arrow|scroll|chevron|carousel|slide/i.test(`${e.className} ${e.dataset.testid} ${e.getAttribute('aria-label')}`)
    && !e.querySelector('img,picture') && !e.textContent.trim();

  // A picture and its title often are two links to the same place: the picture is enough. Buttons on top of a row go too.
  function single(known) {
    const pics = new Map(), rects = [];
    for (const e of known) {
      if (!e.href || !e.querySelector(PIC)) continue;
      const r = box(e);
      if (!large(r) || !drawn(e)) continue;
      rects.push(r);
      pics.has(e.href) ? pics.get(e.href).push(r) : pics.set(e.href, [r]);
    }
    const near = (a, b, by) => a.left < b.right + by && b.left < a.right + by && a.top < b.bottom + by && b.top < a.bottom + by;
    return known.filter((e) => {
      // A row that can take the focus only to hand it on.
      if (!e.matches('a,button,input,select,textarea,summary,video,[role]') || e.matches('[role=tablist]')) return e.querySelectorAll(WHAT).length < 2;
      if (e.href) return !pics.has(e.href) || !!e.querySelector(PIC) || !pics.get(e.href).some((r) => near(r, box(e), 48));
      return !slides(e) || !(box(e).height > 130 || rects.some((r) => near(r, box(e), 0)));
    });
  }

  // Some pages have cards that are neither a link nor a button until a mouse is on them (Hotstar), and words that only
  // show a hand. Cards come in rows, so a picture that is the only one of its size is left out.
  function loose(at) {
    const sizes = new Map(), found = [];
    for (const i of at.querySelectorAll('img,[style*="background-image"]')) {
      let r = box(i);
      if (!large(r) || r.width > innerWidth * 0.6 || i.closest('[aria-hidden=true]')) continue;
      if (holder(i)) continue;
      let e = i;
      for (let p = i.parentElement; p && p !== document.body; p = p.parentElement) {
        const b = box(p);
        if (Math.abs(b.width - r.width) > 6 || Math.abs(b.height - r.height) > 6) break;
        e = p;
      }
      if (found.some((o) => o[0] === e)) continue;
      if ([...e.querySelectorAll(WHAT)].some((k) => { const b = box(k); return b.width * b.height > r.width * r.height * 0.5 && drawn(k); })) continue;
      const w = Math.round(r.width / 4);
      found.push([e, w]);
      sizes.set(w, (sizes.get(w) || 0) + 1);
    }
    const out = found.filter(([, w]) => (sizes.get(w - 1) || 0) + sizes.get(w) + (sizes.get(w + 1) || 0) > 1).map(([e]) => e);
    if (hands.at !== at) hand(at);
    return [...out, ...hands.all.filter((e) => e.isConnected && !out.some((o) => o.contains(e) || e.contains(o)))];
  }

  // Looking at every element takes a while, so it is done once a key has been answered, and only on pages of moderate size.
  let hands = { at: null, all: [] }, soon = 0;
  function hand(at) {
    const all = [], every = (at.body || at).getElementsByTagName('*');
    if (every.length < 4000) {
      for (const e of every) {
        if (!/^(DIV|SPAN|LI|P|LABEL|ARTICLE|svg)$/.test(e.tagName) || getComputedStyle(e).cursor !== 'pointer') continue;
        const r = box(e);
        if (r.width < 12 || r.height < 12 || r.width > innerWidth * 0.8 || (e.parentElement && getComputedStyle(e.parentElement).cursor === 'pointer')) continue;
        if (!holder(e) && !e.querySelector(WHAT)) all.push(e);
      }
    }
    hands = { at, all };
  }
  function later() {
    if (!soon) soon = requestIdleCallback(() => { soon = 0; const g = ground(); if (!bar && !g.matches?.('video')) hand(g); }, { timeout: 1500 });
  }

  // The button that moves the row of what is chosen, if it has one.
  function slider(dir) {
    const c = box(cur), mid = c.left + c.width / 2;
    for (let p = cur.parentElement; p && p !== document.body; p = p.parentElement) {
      if (box(p).height > c.height * 2 + 160) return null;
      const b = [...p.querySelectorAll('button,[role=button]')].filter((e) => {
        const r = box(e), x = r.left + r.width / 2;
        return r.width > 8 && !e.disabled && e.getAttribute('aria-disabled') !== 'true' && !cur.contains(e) && slides(e)
          && (dir === 'right' ? x > mid : x < mid) && r.top < c.bottom && r.bottom > c.top && (dir === 'right' ? r.right > box(p).right - 160 : r.left < box(p).left + 160);
      });
      if (b.length) return b[0];
    }
    return null;
  }

  // Moves the row on and then chooses what came into view.
  let moving = 0;
  function slide(dir, b) {
    const from = cur;
    moving = performance.now();
    b.click();
    setTimeout(() => { moving = 0; if (cur !== from) return; const e = to(dir) || null; if (e && !e.slide) mark(e); else draw(); }, 550);
  }

  function best(list, cost, dir) {
    const found = [];
    for (const e of list) {
      if (e === cur || (cur && (cur.contains(e) || e.contains(cur)))) continue;
      const c = cost(box(e), e);
      if (c !== null && drawn(e)) found.push([c, e]);
    }
    found.sort((a, b) => a[0] - b[0]);
    for (const [, e] of found.slice(0, 200)) {
      const p = part(e);
      if (dir && p < 0.9 && !moving && cur.querySelector(PIC) && e.querySelector(PIC)) { const b = slider(dir); if (b) return { slide: b }; }
      if (p > 0.4) return e;
    }
    return null;
  }

  // Left and right stay in the row, unless there is nothing else in it, as in a menu along the side.
  function next(dir) {
    if (dir === 'up' || dir === 'down') return to(dir);
    return to(dir) || (box(cur).width > innerWidth * 0.4 || to(dir === 'left' ? 'right' : 'left') ? null : to(dir, true));
  }

  function to(dir, far) {
    const c = box(cur), side = dir === 'left' || dir === 'right';
    const cx = c.left + c.width / 2, cy = c.top + c.height / 2, card = large(c) && cur.querySelector(PIC);
    return best(all(), (r) => {
      if (r.width < 12 || r.height < 12 || r.top > innerHeight * 2.4 || r.bottom < -innerHeight * 1.4) return null;
      const x = r.left + r.width / 2, y = r.top + r.height / 2;
      const ahead = dir === 'right' ? r.left - c.right : dir === 'left' ? c.left - r.right : dir === 'down' ? r.top - c.bottom : c.top - r.bottom;
      const on = dir === 'right' ? x - cx : dir === 'left' ? cx - x : dir === 'down' ? y - cy : cy - y;
      const reach = Math.min(side ? c.width : c.height, side ? r.width : r.height) / 2;
      if (on < 4 || ahead < -reach) return null;
      const aside = side ? Math.max(0, r.top - c.bottom, c.top - r.bottom) : Math.max(0, r.left - c.right, c.left - r.right);
      if (side && !far && Math.min(r.bottom, c.bottom) - Math.max(r.top, c.top) < Math.min(r.height, c.height) * 0.3) return null;
      return Math.max(0, ahead) + aside * (side ? 3 : 2) + Math.abs(side ? y - cy : x - cx) * 0.12
        // From card to card, past the small buttons between them; those are reached from the side.
        + (card && !side && r.width < 60 && r.height < 60 ? 400 : 0);
    }, side && !far ? dir : '');
  }

  function first() {
    if (last) return best(all(), (r) => r.bottom < 0 || r.top > innerHeight ? null : Math.hypot(r.left + r.width / 2 - last[0], r.top + r.height / 2 - last[1]));
    // The first large thing with a picture, else the first thing that is not part of the menu, else whatever comes first.
    const inside = (r) => r.top >= -4 && r.bottom <= innerHeight + r.height * 0.5;
    return best(all(), (r, e) => inside(r) && r.width * r.height > 9000 && r.width < innerWidth * 0.8 && e.querySelector('img,picture') ? r.top * 3 + r.left : null)
      || best(all(), (r, e) => inside(r) && r.left > 100 && r.top > 100 && r.width > 90 && !e.closest('nav,header,[role=navigation],[role=banner]') ? r.top * 3 + r.left : null)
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
    if (cur && !cur.isConnected) {
      // The page put something else in its place.
      cur = null;
      setTimeout(() => { if (cur || watching()) return; if (home()) { mark(cur); return; } if (place !== location.href) last = null; if (!last) return; const e = first(); if (e && Math.hypot(box(e).left + box(e).width / 2 - last[0], box(e).top + box(e).height / 2 - last[1]) < 300) mark(e); }, 350);
    }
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

  // A window that opened over what was chosen: the mark does not stay on top of it.
  function behind() {
    const g = ground();
    if (cur && g !== document && !g.contains(cur)) { under = cur; where = last; cur = last = null; draw(); }
  }
  // Once it is closed, the mark goes back to where it was; the page may have made that anew.
  function home() {
    if (cur || !under || ground() !== document) return false;
    if (under.isConnected && box(under).width) cur = under; else last = where;
    under = null;
    return !!cur;
  }

  function mark(e) {
    cur = e;
    if (e) {
      const r = box(e), room = innerHeight * 0.12;
      const off = r.top < room || r.bottom > innerHeight - room || r.left < 0 || r.right > innerWidth;
      if (off && !watching()) e.scrollIntoView({ block: 'center', inline: 'nearest', behavior: 'smooth' });
      const f = field();
      if (f && !parts(f).includes(e)) f.blur(); // what is typed goes to the box that is marked, or nowhere
      if (!e.matches('input,textarea,select')) e.focus({ preventScroll: true });
    }
    until = performance.now() + 700;
    follow();
  }

  // The box the page takes text in now. The PC only learns which one it is, what kind it is and what it asks for; of a
  // search also what stands in it.
  const takes = (e) => !!e && !e.readOnly && !e.disabled && (e.matches('textarea') || (e.matches('input') && /^(text|search|email|password|tel|number|url)$/.test(e.type)));
  function field() {
    let e = document.activeElement;
    while (e?.shadowRoot?.activeElement) e = e.shadowRoot.activeElement;
    return takes(e) && box(e).width ? e : null;
  }
  // A code often has a box for every figure; together they count as one.
  function parts(e) {
    if (e.maxLength !== 1) return [e];
    const every = [...(e.form || document).querySelectorAll('input')].filter((i) => i.maxLength === 1 && i.type === e.type && takes(i) && drawn(i));
    return every.includes(e) ? every : [e];
  }
  function kind(e) {
    if (e.type === 'password' || e.type === 'email') return e.type;
    if (/^(tel|number)$/.test(e.type) || /^(tel|numeric|decimal)$/.test(e.inputMode)) return 'number';
    const says = ['role', 'name', 'id', 'placeholder', 'aria-label', 'data-testid'].map((a) => e.getAttribute(a)).join(' ');
    return e.type === 'search' || e.closest('[role=search]') || /search/i.test(says) ? 'search' : 'text';
  }
  // Every box that is chosen gets a number of its own, so that nothing typed for one ends up in another.
  let typing = null, turn = Math.floor(performance.timeOrigin % 1e9);
  function chosen() {
    const e = field();
    if (e && !(typing && parts(e).includes(typing))) turn++;
    typing = e;
    if (!e) return null;
    const k = kind(e);
    return { n: turn, kind: k, hint: e.placeholder || e.getAttribute('aria-label') || e.labels?.[0]?.innerText || '', text: k === 'search' ? e.value : '' };
  }
  function type(n, s) {
    if (chosen()?.n !== n) return {};
    const e = field(), every = parts(e);
    if (!every.includes(cur)) mark(every[0]);
    const put = (i, t) => { if (i.value === t) return; i.focus({ preventScroll: true }); i.select(); document.execCommand(t ? 'insertText' : 'delete', false, t); };
    if (every.length > 1) {
      every.forEach((i, at) => put(i, s[at] || ''));
      every[Math.min(s.length, every.length - 1)].focus({ preventScroll: true });
    } else put(e, s);
    until = performance.now() + 700;
    follow();
    return { done: true };
  }
  // The end of a search; in a form first the next box that is still empty.
  function enter(n) {
    if (chosen()?.n !== n) return {};
    const e = field(), own = parts(e);
    if (kind(e) !== 'search' && e.form) {
      const every = [...e.form.querySelectorAll('input,textarea')].filter((i) => takes(i) && drawn(i) && box(i).width > 12);
      const more = every.slice(every.indexOf(own[own.length - 1]) + 1).find((i) => !i.value);
      if (more) { mark(more); more.focus({ preventScroll: true }); return { done: true }; }
    }
    return { key: 'Enter' };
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

  function scroller(g) {
    const can = (e) => e.scrollHeight > e.clientHeight + 4 && /auto|scroll/.test(getComputedStyle(e).overflowY);
    for (let p = cur || (g === document ? null : document.elementFromPoint(innerWidth / 2, innerHeight / 2)); p && p !== document.body; p = p.parentElement) if (can(p)) return p;
    return document.scrollingElement || document.body;
  }

  function point(e) {
    const r = box(e), l = Math.max(r.left, 0), t = Math.max(r.top, 0), w = Math.min(r.right, innerWidth) - l, h = Math.min(r.bottom, innerHeight) - t;
    if (w <= 0 || h <= 0) return null;
    for (const [x, y] of [[0.5, 0.5], [0.5, 0.25], [0.25, 0.5], [0.75, 0.75], [0.15, 0.15]]) {
      const p = [l + w * x, t + h * y], at = document.elementFromPoint(p[0], p[1]);
      if (at && (e.contains(at) || at.contains(e))) return p;
    }
    return null;
  }

  let place = ''; // the address at the last arrow
  let seen = false; // whether the page has drawn anything
  function answer(k, n, s) {
    if (k === 'type') return type(n, String(s));
    if (k === 'enter') return enter(n);
    const v = video();
    if (k === 'state') {
      seen ||= performance.getEntriesByName('first-contentful-paint').length > 0;
      const tube = /(^|\.)youtube\.com$/.test(location.hostname) && location.pathname === '/watch';
      return { seen, play: !!v && !v.paused && !v.ended, watch: watching(), title: document.title, box: chosen(), fill: tube && !field() && !document.fullscreenElement && !!v && v.readyState > 2 && !v.paused };
    }
    if (k === 'play') { if (v) v.paused ? v.play().catch(() => {}) : v.pause(); return { done: true }; }
    tapped = performance.now();
    hide();
    if (k === 'back') {
      if (bar) { bar = 0; mark(null); return { done: true }; }
      if (document.fullscreenElement) { document.exitFullscreen(); return { done: true }; }
      const g = ground();
      if (g !== document) {
        // A window that does not listen to Escape is closed by its own button, or has become a page of its own.
        const at = location.href;
        setTimeout(() => {
          if (ground() !== g || location.href !== at || document.fullscreenElement) return;
          const x = [...g.querySelectorAll('button,[role=button]')].find((e) => /close|dismiss/i.test(`${e.dataset.testid} ${e.getAttribute('aria-label')} ${e.className}`) && !huge(e) && drawn(e));
          if (x) { x.click(); asked = listed = -1; } else if (!g.matches('dialog,[role]')) history.back();
        }, 450);
        return { done: true, key: 'Escape' };
      }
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
    // On a new page the pointer still lies where it pressed last, and would open whatever comes under it.
    const away = k !== 'ok' && place !== location.href ? { hover: [innerWidth - 2, innerHeight - 2] } : {};
    if (cur && (!cur.isConnected || !box(cur).width)) cur = null;
    if (!cur && place !== location.href) last = null; // a new page starts at its beginning
    place = location.href;
    behind();
    home();
    if (!cur && field() && drawn(field())) cur = field();
    if (k === 'ok') {
      if (cur === typing) typing = null; // asked for once more
      if (!cur) { mark(first()); return {}; }
      const p = point(cur), r = box(cur);
      if (p) { for (const t of [350, 900, 2000]) setTimeout(behind, t); return { tap: p }; }
      // Scrolled away meanwhile: nothing is pressed that cannot be seen.
      if (r.bottom <= 0 || r.top >= innerHeight) mark(cur); else cur.click();
      return {};
    }
    if (moving && now - moving < 700) return {};
    setTimeout(later, 250);
    const to = cur ? next(k) : first();
    if (to?.slide) slide(k, to.slide);
    else if (to) mark(to);
    // An empty page is still loading and stays where it is.
    else if ((cur || last) && (k === 'down' || k === 'up')) { scroller(g).scrollBy({ top: innerHeight * (k === 'down' ? 0.6 : -0.6), behavior: 'smooth' }); until = now + 900; follow(); }
    if (bar && cur) { const r = box(cur); return { hover: [r.left + r.width / 2, r.top + r.height / 2] }; }
    return away;
  }
  Object.defineProperty(window, '__redDeck', { value: (k, n, s) => { try { return answer(k, n, s); } catch (e) { return { error: String(e) }; } } });
})();
