/* قياس زيارات الموقع: Google Analytics عبر Tag Manager. بلا إعلانات ولا تخصيص. التطبيق لا علاقة له بهذا الملف. */
(function (w, d) {
  var id = d.currentScript && d.currentScript.dataset.id;
  if (!id || location.hostname !== 'mawja.khaledidrees.com') return;
  w.dataLayer = w.dataLayer || [];
  w.gtag = function () { w.dataLayer.push(arguments); };
  var no = 'denied', ads = { ad_storage: no, ad_user_data: no, ad_personalization: no };
  gtag('consent', 'default', Object.assign({ analytics_storage: no, region: 'AT BE BG HR CY CZ DK EE FI FR DE GR HU IE IT LV LT LU MT NL PL PT RO SK SI ES SE IS LI NO GB CH'.split(' ') }, ads));
  gtag('consent', 'default', Object.assign({ analytics_storage: 'granted' }, ads));
  gtag('set', { allow_google_signals: false, allow_ad_personalization_signals: false });
  gtag('js', new Date());
  var s = d.createElement('script');
  s.async = true; s.src = 'https://www.googletagmanager.com/gtm.js?id=' + id;
  d.head.appendChild(s);
  d.addEventListener('click', function (e) {
    var a = e.target.closest && e.target.closest('a[href]');
    if (!a) return;
    var h = a.href, lang = d.documentElement.lang;
    if (/\.apk(\?|$)/.test(h)) gtag('event', 'apk_download', { file_name: h.split('/').pop().split('?')[0], site_language: lang });
    else if (/wa\.me|api\.whatsapp\.com/.test(h)) gtag('event', 'whatsapp_click', { site_language: lang });
    else if (/paypal\./.test(h)) gtag('event', 'paypal_click', { site_language: lang });
    else if (/\/support\/$/.test(a.pathname) && a.host === location.host) gtag('event', 'support_click', { site_language: lang });
  }, true);
})(window, document);
