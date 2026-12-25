# ALDI-Nachbucher

[![تنزيل APK](https://img.shields.io/badge/APK_%D8%AA%D9%86%D8%B2%D9%8A%D9%84-202B78?style=for-the-badge&logo=android&logoColor=white)](https://github.com/buddy-ctrlhub/aldi-nachbucher/releases/latest/download/aldi-nachbucher.apk)

[Deutsch](README.md) · [English](README.en.md) · العربية

تطبيق أندرويد صغير لمشتركي ALDI TALK مع «Unendlich nachbuchen» (شحن لا نهائي): يقرأ حجم البيانات المتبقي مباشرة من بوابة العملاء ويشحن 1 غيغابايت مجانية تلقائيًا عندما يتبقى أقل من 1 غيغابايت – في الخلفية، دون فتح تطبيق ALDI TALK.

## لماذا يوجد

مع «Unendlich nachbuchen» تمنحك ALDI TALK 1 غيغابايت مجانية بلا حدود – لكن فقط عندما تكون تحت 1 غيغابايت وتشحنها بنفسك. من يحتاج ذلك عدة مرات في اليوم يتعب من الكتابة: افتح التطبيق، ابحث عن الزر، اكتب رمز التأكيد. هذا التطبيق يفعلها عنك.

## الميزات

- **الحجم المتبقي** مباشرة من بوابة عملاء ALDI TALK
- **شحن تلقائي** لـ 1 غيغابايت المجانية تحت 1 غيغابايت – الشحن المدفوع والشراء والخيارات وتغيير الباقة محجوبة تمامًا
- **رمز التأكيد (OTP)**: يُقرأ عند الحاجة من إشعار الرسالة النصية ويُدخل تلقائيًا
- **تسجيل الدخول في حقول التطبيق نفسه**: يُنسخ الرقم وكلمة المرور بشكل خفي إلى البوابة – كلمة المرور لا تُحفظ أبدًا
- **عرض الشبكة**: التنزيل والرفع وزمن الاستجابة واستهلاك البيانات
- **خدمة خلفية** تعمل من تلقاء نفسها بعد إعادة التشغيل

## كيف بُني

| الجزء | المهمة |
| --- | --- |
| `MainActivity` | الواجهة: الحجم المتبقي وقيم الشبكة وحقول الدخول والمفتاح |
| `MonitorService` | خدمة أمامية: WebView خفي على بوابة العملاء، يفحص الحجم المتبقي عبر API الخفيف (كل 30–60 ثانية قرب 1 GB، وإلا كل 2–30 دقيقة؛ وفوراً عند حركة بيانات الهاتف) ويشحن عند الحاجة |

تسجيل الدخول والشحن يعملان عبر JavaScript داخل WebView: تُملأ الحقول بأحداث إدخال حقيقية وتُضغط الأزرار بسلسلة أحداث مؤشر كاملة – كما يفعل الإصبع. رمز التأكيد يأتي من إشعار الرسالة النصية.

## الأذونات

| الإذن | لماذا |
| --- | --- |
| `INTERNET` | بوابة ALDI |
| الوصول إلى الإشعارات | رمز التأكيد من إشعار الرسالة |
| `FOREGROUND_SERVICE(_DATA_SYNC)` | المراقبة في الخلفية |
| `POST_NOTIFICATIONS` | إشعار الخدمة |
| `RECEIVE_BOOT_COMPLETED` | التشغيل التلقائي بعد إعادة التشغيل |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | الاستمرار على أجهزة Samsung |

## الخصوصية

كل شيء يبقى على الجهاز: لا حساب عندنا، لا تتبع، لا تحليلات. الرقم وكلمة المرور يبقيان في الذاكرة أثناء تسجيل الدخول فقط ولا يُحفظان ولا يُسجَّلان. لا علاقة للتطبيق بشركة ALDI أو ALDI TALK – إنه يستخدم فقط بوابة العملاء الرسمية التي تسجّل فيها بنفسك.

## بناؤه بنفسك

الأسهل بالسكربتات الموجودة في المستودع: `./build-fdroid.sh` ينتج `build/app-unsigned.apk` و`./build-aab.sh` حزمة Play. أو يدويًا: تحتاج JDK 17 وأدوات بناء أندرويد (`aapt2`، `d8`، `apksigner`) وملف `android.jar`. بلا Gradle:

1. ترجمة الموارد: `aapt2 compile --dir res -o res.zip`
2. الربط: `aapt2 link -I android.jar --manifest AndroidManifest.xml --java gen -o base.apk res.zip`
3. ترجمة جافا: `javac --release 8 -classpath android.jar -d classes $(find java gen -name '*.java')`
4. التحويل إلى dex: `d8 --min-api 26 --lib android.jar --output dex $(find classes -name '*.class')`
5. ضمّ `classes.dex` إلى `base.apk` وتوقيعه بـ `apksigner`

ملف `app.properties` يحتوي `versionCode` و`versionName` و`minSdk`.

## الرخصة

MIT، انظر [LICENSE](LICENSE).

---

صُنع بشغف بواسطة Buddy
