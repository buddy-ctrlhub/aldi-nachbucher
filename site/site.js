(function () {
  var texts = document.querySelectorAll('[data-release]');
  if (!texts.length) return;
  var lines = document.querySelectorAll('.release');
  var KEY = 'aldi-nachbucher-release-v2';

  function render(text, ok) {
    texts.forEach(function (el) { el.textContent = text; });
    lines.forEach(function (el) { el.classList.toggle('is-ok', !!ok); });
  }

  var cached = null;
  try { cached = JSON.parse(localStorage.getItem(KEY) || 'null'); } catch (e) {}
  if (cached && cached.text) render(cached.text, cached.ok);

  fetch('https://api.github.com/repos/buddy-ctrlhub/aldi-nachbucher/releases/latest')
    .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.json(); })
    .then(function (d) {
      if (!d.tag_name) throw new Error('kein Tag');
      var day = d.published_at ? new Date(d.published_at).toLocaleDateString('de-DE') : '';
      var txt = 'Version ' + d.tag_name.replace(/^v/, '') + (day ? ' · ' + day : '');
      render(txt, true);
      try { localStorage.setItem(KEY, JSON.stringify({ text: txt, ok: true })); } catch (e) {}
    })
    .catch(function () {
      if (!cached || !cached.text) render('Version auf GitHub', false);
    });
})();
