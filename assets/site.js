// Theme toggle (remembered per browser), mobile menu, latest version on the download page.
(function () {
  var root = document.documentElement;
  try { var t = localStorage.getItem('fd_theme'); if (t) root.setAttribute('data-theme', t); } catch (e) { /* private mode */ }
  document.addEventListener('DOMContentLoaded', function () {
    var b = document.querySelector('.theme');
    if (b) b.addEventListener('click', function () {
      var dark = root.getAttribute('data-theme') ? root.getAttribute('data-theme') === 'dark' : matchMedia('(prefers-color-scheme: dark)').matches;
      var next = dark ? 'light' : 'dark';
      root.setAttribute('data-theme', next);
      try { localStorage.setItem('fd_theme', next); } catch (e) { /* ignore */ }
    });
    var m = document.querySelector('.menu-btn'), n = document.querySelector('.nav');
    if (m && n) m.addEventListener('click', function () { var o = n.classList.toggle('open'); m.setAttribute('aria-expanded', o); });
    var v = document.querySelectorAll('[data-version]');
    if (v.length) fetch('update.json?t=' + Date.now()).then(function (r) { return r.ok ? r.json() : null; }).then(function (j) {
      if (!j) return;
      v.forEach(function (el) { el.textContent = el.getAttribute('data-version').replace('{v}', j.version).replace('{d}', j.released || ''); });
    }).catch(function () {});
  });
})();
