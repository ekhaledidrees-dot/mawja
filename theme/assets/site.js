(function () {
  var d = document, b = d.querySelector('.burger'), n = d.getElementById('menu');
  d.documentElement.classList.add('js');
  if (b && n) {
    var set = function (open) { b.setAttribute('aria-expanded', open); n.classList.toggle('open', open); };
    b.addEventListener('click', function () { set(b.getAttribute('aria-expanded') !== 'true'); });
    d.addEventListener('keydown', function (e) {
      if (e.key !== 'Escape') return;
      if (b.getAttribute('aria-expanded') === 'true') { set(false); b.focus(); }
      var o = n.querySelector('details[open]');
      if (o) { o.open = false; o.querySelector('summary').focus(); }
    });
  }
  var toc = d.querySelector('.toc');
  if (toc && matchMedia('(min-width:1000px)').matches) toc.open = true;
  d.addEventListener('click', function (e) {
    var o = d.querySelector('.drop[open]');
    if (o && !o.contains(e.target)) o.open = false;
    var c = e.target.closest('.copy');
    if (c && navigator.clipboard) navigator.clipboard.writeText(c.dataset.copy).then(function () {
      var t = c.textContent; c.textContent = c.dataset.done;
      setTimeout(function () { c.textContent = t; }, 1600);
    });
  });
  var r = d.querySelector('.receipt');
  if (r) d.querySelector('.sums').addEventListener('change', function (e) {
    r.href = r.dataset.base + encodeURIComponent(r.dataset.say.replace('{n}', e.target.value));
  });
})();
