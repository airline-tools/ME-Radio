<div align="center">

<img src="https://raw.githubusercontent.com/me-radio/ME-Radio/main/readme/icon.png" alt="ME Radio" width="120">

# ME Radio

**مشغّل راديو إنترنت مجاني لأجهزة Android**

استمع إلى محطاتك المفضلة، اكتشف محطات من حول العالم، وتابع المحتوى الإخباري والصوتي من تطبيق واحد.

[تحميل التطبيق](https://me-radio.github.io/ME-Radio/) · [أحدث إصدار APK](https://github.com/me-radio/ME-Radio/releases/latest) · [كل الإصدارات](https://github.com/me-radio/ME-Radio/releases)

![Platform](https://img.shields.io/badge/Platform-Android-3DDC84)
![License](https://img.shields.io/badge/License-GPL--3.0-blue)
![Latest Release](https://img.shields.io/github/v/release/me-radio/ME-Radio?logo=github)

</div>

## المميزات

- الاستماع إلى محطات راديو الإنترنت.
- البحث واكتشاف المحطات وحفظ المفضلة.
- تشغيل الصوت في الخلفية مع عناصر التحكم في التشغيل.
- قسم للأخبار والنشرات الصوتية.
- محرك صوت عربي اختياري قابل للتنزيل لتحسين نطق الأخبار، مع دعم العمل دون اتصال بعد تثبيته.
- واجهة مصممة لتجربة استخدام مريحة على Android.

## التحميل والتثبيت

1. افتح [صفحة تحميل ME Radio](https://me-radio.github.io/ME-Radio/).
2. اضغط على **تحميل التطبيق** للحصول على أحدث ملف APK.
3. افتح الملف بعد اكتمال التحميل، واسمح بالتثبيت من هذا المصدر إذا طلب Android ذلك.
4. افتح التطبيق وابدأ الاستماع.

يمكنك أيضًا تنزيل الإصدار مباشرة من [GitHub Releases](https://github.com/me-radio/ME-Radio/releases/latest).

## محرك النطق العربي الاختياري

يوفر المشروع حزمة مستقلة لمحرك النطق العربي. ليست مطلوبة لتشغيل الراديو، ويمكن تثبيتها من [إصدارات محرك النطق](https://github.com/me-radio/ME-Radio/releases?q=speech-engine).

## للمطورين

المشروع مبني باستخدام Kotlin وCompose Multiplatform، مع تنفيذ Android الحالي. يتم بناء ملف APK ونشره تلقائيًا عند تحديث الفرع الرئيسي `main`.

- ملف البناء: [android-build.yml](.github/workflows/android-build.yml)
- حزمة محرك النطق: [package-speech-engine.yml](.github/workflows/package-speech-engine.yml)

## الترخيص ونسب العمل

هذا المشروع مبني على مشروع **RadioWave** مفتوح المصدر من [OneDroid](https://github.com/OneDroid/RadioWave)، وتم تطويره وتخصيصه ليصبح ME Radio. يحتفظ المشروع بترخيص GNU GPL v3؛ راجع ملف [LICENSE](LICENSE) للتفاصيل.

نحتفظ بالإشارة إلى المشروع الأصلي ومساهميه احترامًا للترخيص والعمل المفتوح المصدر.

---

© ME Radio
