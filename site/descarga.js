// The links in the page already point to a working APK. This only moves them to the
// newest release, so the page does not need an edit for every version.
(function () {
  var repo = 'https://github.com/gabigaleano/waydash/releases/download/';

  function each(selector, change) {
    Array.prototype.forEach.call(document.querySelectorAll(selector), change);
  }

  fetch('https://api.github.com/repos/gabigaleano/waydash/releases/latest')
    .then(function (answer) { return answer.ok ? answer.json() : Promise.reject(answer.status); })
    .then(function (release) {
      var apk = release.assets.filter(function (file) {
        return /\.apk$/.test(file.name) && file.browser_download_url.indexOf(repo) === 0;
      })[0];
      if (!apk) return;
      each('[data-apk]', function (link) { link.href = apk.browser_download_url; });
      each('[data-version]', function (text) { text.textContent = release.tag_name.replace(/^v/, ''); });
      each('[data-peso]', function (text) { text.textContent = Math.round(apk.size / 1e6); });
      each('[data-archivo]', function (text) { text.textContent = apk.name; });
    })
    .catch(function () { /* the links written in the page stay */ });

  // iPadOS says it is a Mac; a Mac has no touch screen.
  var iOS = /iPhone|iPad|iPod/.test(navigator.userAgent) ||
    (/Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1);
  if (iOS) document.querySelector('.nota-iphone').hidden = false;

  // After the download starts, the next thing to read is what Android is about to ask.
  document.querySelector('.portada .descarga').addEventListener('click', function () {
    if (!iOS) setTimeout(function () { document.getElementById('instalar').scrollIntoView(); }, 600);
  });
})();
