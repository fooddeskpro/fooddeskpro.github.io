// Theme toggle (remembered per browser), mobile menu, feature tabs, sale counter, latest version.
(function () {
  var root = document.documentElement;
  try { var t = localStorage.getItem('fd_theme'); if (t) root.setAttribute('data-theme', t); } catch (e) { /* private mode */ }
  document.addEventListener('DOMContentLoaded', function () {
    var b = document.querySelector('.theme:not(.menu-btn)');
    if (b) b.addEventListener('click', function () {
      var dark = root.getAttribute('data-theme') ? root.getAttribute('data-theme') === 'dark' : !matchMedia('(prefers-color-scheme: light)').matches;
      var next = dark ? 'light' : 'dark';
      root.setAttribute('data-theme', next);
      try { localStorage.setItem('fd_theme', next); } catch (e) { /* ignore */ }
    });
    var m = document.querySelector('.menu-btn'), n = document.querySelector('.nav');
    if (m && n) m.addEventListener('click', function () { var o = n.classList.toggle('open'); m.setAttribute('aria-expanded', o); });

    // feature tabs: without JS every panel shows one under another
    document.querySelectorAll('[data-tabs]').forEach(function (box) {
      var btns = box.querySelectorAll('[role="tab"]'), panels = box.querySelectorAll('[role="tabpanel"]');
      box.classList.add('js-tabs');
      function show(i) {
        btns.forEach(function (x, j) { x.setAttribute('aria-selected', i === j); x.tabIndex = i === j ? 0 : -1; });
        panels.forEach(function (p, j) { p.hidden = i !== j; });
      }
      btns.forEach(function (x, i) {
        x.addEventListener('click', function () { show(i); });
        x.addEventListener('keydown', function (e) {
          var k = e.key === 'ArrowRight' ? 1 : e.key === 'ArrowLeft' ? -1 : 0;
          if (k) { var nx = (i + k + btns.length) % btns.length; show(nx); btns[nx].focus(); }
        });
      });
      show(0);
    });

    // hero sale counter: counts up once
    var c = document.querySelector('[data-count]');
    if (c) {
      var to = +c.getAttribute('data-count'), fmt = function (v) { return 'Rs ' + Math.round(v).toLocaleString('en-US'); };
      if (matchMedia('(prefers-reduced-motion: reduce)').matches) c.textContent = fmt(to);
      else { var t0 = null; c.textContent = fmt(0); setTimeout(function () { requestAnimationFrame(function step(ts) { t0 = t0 || ts; var p = Math.min(1, (ts - t0) / 1400); c.textContent = fmt(to * (1 - Math.pow(1 - p, 3))); if (p < 1) requestAnimationFrame(step); }); }, 900); }
    }

    var v = document.querySelectorAll('[data-version]');
    if (v.length) fetch('update.json?t=' + Date.now()).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
      if (!j) return;
      v.forEach(function (el) { el.textContent = el.getAttribute('data-version').replace('{v}', j.version).replace('{d}', j.released || ''); });
    }).catch(function () {});
  });
})();
