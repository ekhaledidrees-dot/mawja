# موجة

تطبيق أندرويد للتحكم بالشبكة: تثبيت 4G أو 5G لكل شريحة، والواي فاي والبيانات، وفحص الاتصال، والسرعة، واستهلاك التطبيقات. بلا إعلانات ولا تتبع.

- الموقع والتنزيل: https://mawja.khaledidrees.com
- المعرّف: `com.khaled.mawja`
- الأدنى: أندرويد 7 (‏32 و64 بت)
- التحكم المباشر: أندرويد 11 فأحدث، يُفعّل مرة واحدة من داخل التطبيق

## البناء

```bash
./gradlew :app:testDebugUnitTest :app:assembleRelease
```

ملف `keystore.properties` ومفتاح التوقيع محفوظان خارج المشروع عمدًا.

## أين يبدأ القارئ

- ملف `Power.kt`: التفعيل وإعادة الوصل
- ملف `Shell.kt`: الأوامر المنفّذة بصلاحية الصدفة
- ملف `ShellLink.kt`: القناة الموثّقة بين التطبيق وعملية الصدفة
- ملف `ModeSwitch.kt`: التحقق من الشبكة والرجوع التلقائي
- ملف `Diagnosis.kt`: الحكم على سبب العطل
- ملف `Guard.kt`: حجب المواقع والتطبيقات، وتجربة الحجب من داخل VPN
- مجلد `router/`: التعرف على الراوتر والدخول إليه، والفحص من الداخل (`Inspect.kt`)، والمراقبة (`RouterWatch.kt`)، وملف لكل عائلة راوترات
- مجلد `devices/`: نوع كل جهاز من اسمه وعنوانه وما يعلنه عن نفسه، والقائمة `assets/vendors.txt` يولّدها `tools/make_vendors.py`
- مجلد `house/`: الأشخاص والحصص وباقة البيت، والقرار في `Rules`
- مجلد `share/`: هاتف في البيت يعطي عدّاده لصاحب البيت، بموافقته
- ملف `Hold.kt`: التمسك بـ4G أو 5G مع بقاء المكالمات
- ملف `router/Advice.kt`: القيمة الأفضل لكل إعداد، و`router/Anywhere.kt`: فهم صفحات أي راوتر

## مكتبات

مكتبة libadb-android وspake2-java (رخصة Apache 2.0، ولإحدى تبعياتهما رخصة LGPL)، وConscrypt وBouncy Castle، وخط IBM Plex Sans Arabic (رخصة OFL).

أسماء حقول بعض الراوترات مأخوذة من مشروع bawaba (رخصة MIT، نصها في `licenses/`).

قائمة صانعي بطاقات الشبكة من حزمة oui-data (رخصة BSD-2)، والأيقونات من Material Icons (رخصة Apache 2.0). ورسم رمز QR بمكتبة ZXing (رخصة Apache 2.0).

## الرخصة

الكود برخصة GPL-3.0، ونصها في ملف `LICENSE`.

---

**Mawja** is an ad-free Android app to control Wi-Fi, 4G/5G, SIMs and your router, in Arabic and English. No ads, no tracking. Android 7+ (32-bit and 64-bit); direct network control needs Android 11+. Site and download: https://mawja.khaledidrees.com/en/
