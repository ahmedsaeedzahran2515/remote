# تشغيل المشروع ونشره

الخطوات دي محتاجة حساباتك إنت، فمحدش يقدر يعملها بدالك. اعملها بالترتيب.
كل كلمة سر أو مفتاح مكانه **GitHub ← Settings ← Secrets and variables ← Actions** بس. ماتكتبش أي حاجة منهم في الريبو أو في شات.

## 1. السيرفر والموقع ولوحة التحكم

1. اعمل حساب على [Cloudflare](https://dash.cloudflare.com/sign-up).
2. من **Workers & Pages** افتح الصفحة مرة واحدة عشان يتعمل لك عنوان `workers.dev`، وانسخ **Account ID**.
3. من **My Profile ← API Tokens ← Create Token** استخدم قالب **Edit Cloudflare Workers**، وزوّد عليه صلاحية **Account ← D1 ← Edit**.
4. في GitHub أضف الأسرار دي:

| الاسم | القيمة |
| --- | --- |
| `CLOUDFLARE_API_TOKEN` | التوكن من الخطوة 3 |
| `CLOUDFLARE_ACCOUNT_ID` | الرقم من الخطوة 2 |
| `ADMIN_PASSWORD` | كلمة سر للوحة التحكم، 12 حرف على الأقل |

5. من **Actions ← نشر السيرفر ← Run workflow**. لما يخلص هيطلع لك رابط الموقع ورابط `/admin`.
6. افتح `/admin`، ومن **الإعدادات** اكتب إيميل الدعم. الإيميل ده بيظهر لكل الناس في الموقع والتطبيق، وGoogle Play بتطلبه.
7. في GitHub من تبويب **Variables** أضف `API_BASE_URL` بقيمة رابط الموقع من غير `/` في الآخر.

النشر مبيحصلش لوحده مع كل تعديل. كرر الخطوة 5 لما تحب تنزّل تغيير في السيرفر.

## 2. مفتاح توقيع التطبيق

زي الشرح في [README](../README.md#مفتاح-التوقيع). بعد إضافته كل build بيطلع:

- `apk`: للتجربة المباشرة.
- `google-play-aab`: الملف اللي بيترفع على Google Play.

من غير المفتاح بتطلع نسخة تجريبية كل مميزاتها مفتوحة ومفيهاش اشتراك.

## 3. Google Play

1. اعمل حساب مطور على [Play Console](https://play.google.com/console/signup)، وكمّل ملف المدفوعات عشان تقدر تستلم فلوس.
2. اعمل تطبيق جديد، واسمه ووصفه وصوره جاهزين في [`store/LISTING.md`](../store/LISTING.md).
3. ارفع ملف `aab` على **Internal testing**. صفحة الاشتراكات مش بتفتح قبل أول رفع.
4. من **Monetize ← Subscriptions** اعمل اشتراك، والـ Product ID لازم يكون `premium` بالظبط.
5. جوه الاشتراك اعمل base plan أو أكتر من نوع **Auto-renewing**، زي `monthly` و`yearly`، وحط الأسعار وفعّلهم. التطبيق بياخد السعر من Google، فتغييره مش محتاج تحديث.
6. ماتعملش Free trial من Google: أقل مدة عندهم [3 أيام](https://support.google.com/googleplay/android-developer/answer/12154973). اليوم المجاني بيتحسب من التطبيق والسيرفر، ومدته بتتغير من لوحة التحكم.

لو حساب المطور شخصي وجديد، Google بتطلب [اختبار مقفول بـ 12 شخص لمدة 14 يوم متواصلين](https://support.google.com/googleplay/android-developer/answer/14151465) قبل النشر للكل.

## 4. ربط الاشتراكات بالسيرفر

من غير الجزء ده السيرفر مش هيقدر يتأكد من الاشتراكات. التطبيق وقتها بيعتمد على رد Google Play على الموبايل نفسه، فاللي دفع مش بيتقفل عليه.

1. من [Google Cloud Console](https://console.cloud.google.com) اعمل مشروع، وفعّل **Google Play Android Developer API**.
2. اعمل **Service account**، ونزّل مفتاح JSON ليه.
3. في Play Console من **Users and permissions** ادعي إيميل الـ service account، وادّيله على التطبيق: عرض بيانات التطبيق، وعرض البيانات المالية، وإدارة الطلبات والاشتراكات.
4. في GitHub أضف سر `GOOGLE_SERVICE_ACCOUNT` فيه محتوى ملف JSON كله، وامسح الملف من جهازك.
5. للإشعارات الفورية (التجديد والإلغاء والاسترجاع): أضف سر `RTDN_KEY` فيه نص عشوائي طويل من حروف وأرقام.
6. من **Pub/Sub** في Google Cloud اعمل Topic، وادّي `google-play-developer-notifications@system.gserviceaccount.com` دور **Pub/Sub Publisher** عليه.
7. اعمل للـ Topic اشتراك **Push** على العنوان ده، وبدّل الجزئين بتوعك:

```text
https://YOUR-SITE/v1/play/rtdn?key=YOUR-RTDN-KEY
```

8. في Play Console من **Monetization setup** حط اسم الـ Topic، وابعت إشعار تجربة. لازم يظهر في **السجل** في لوحة التحكم.
9. شغّل **نشر السيرفر** تاني، وفي **الإعدادات** هتلاقي الربط بقى مكتمل.

## 5. قبل النشر للكل

1. في Play Console من **License testing** أضف حسابك، عشان تجرب الدفع من غير خصم حقيقي.
2. نزّل التطبيق من رابط الاختبار، وجرّب: أول فتح، والاشتراك، والإلغاء، ومسح التطبيق وتنزيله تاني واسترجاع الاشتراك.
3. من لوحة التحكم أوقف التجربة لجهازك بتقليل مدتها قبل أول فتح، وشوف شاشة الاشتراك.
4. بعد النشر أضف Variable باسم `PLAY_URL` فيه رابط التطبيق في المتجر، وشغّل **نشر السيرفر**. زرار الموقع هيتحول من "قريبًا" لرابط التحميل.

## حاجات محتاجة قرارك

- **الريبو Public.** أي حد يقدر يشوف الكود ويبني نسخة من غير اشتراك. لو التطبيق هيتباع، حوّله Private من **Settings ← General ← Danger Zone**.
- **أكواد قديمة رخصتها مش واضحة.** ملف `matrix_ir_codes.json` وجزء من ترتيب ريموت S4+ أصلهم ملفات مش داخلة صراحة في رخصة CC0. التفاصيل في [NOTICE.md](../NOTICE.md).
