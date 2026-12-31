/* يحسب بصمة الملف داخل المتصفح ويقارنها بالبصمات المنشورة. لا يُرسل شيء. */
(function () {
  var box = document.querySelector('.checker');
  if (!box) return;
  var known = JSON.parse(box.dataset.known), say = JSON.parse(box.dataset.say);
  var out = box.querySelector('.out'), code = box.querySelector('code');
  box.querySelector('input').addEventListener('change', function () {
    var f = this.files[0];
    if (!f) return;
    this.value = '';
    box.className = 'checker';
    code.hidden = true;
    if (!window.crypto || !crypto.subtle) { out.textContent = say.old; return; }
    out.textContent = say.wait;
    f.arrayBuffer().then(function (b) { return crypto.subtle.digest('SHA-256', b); }).then(function (h) {
      var hex = Array.from(new Uint8Array(h), function (x) { return x.toString(16).padStart(2, '0'); }).join('');
      code.textContent = hex;
      code.hidden = false;
      if (known[hex]) { box.classList.add('ok'); out.textContent = say.yes + ' ' + known[hex] + '.'; }
      else if (!Object.keys(known).length) out.textContent = say.none;
      else { box.classList.add('bad'); out.textContent = say.no; }
    }).catch(function () { out.textContent = say.old; });
  });
})();
