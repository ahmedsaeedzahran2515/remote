# مصادر الأكواد ورخصها

| المصدر | الرخصة | داخل التطبيق؟ | السبب |
| --- | --- | --- | --- |
| `matrix_ir_codes.json` | مرفق من صاحب التطبيق | نعم، كما هو | طلب صاحب التطبيق. المجموعات الست فيه مأخوذة من مجلد `IR_Plus` في Flipper-IRDB (شوف الملاحظة تحت) |
| [Flipper-IRDB](https://github.com/Lucaslhm/Flipper-IRDB) | CC0-1.0 | جزئيًا | الـ README يستثني كل ما أضيف قبل commit [`2319685`](https://github.com/Lucaslhm/Flipper-IRDB/commit/2319685f2cbf0cd3f809609622cade14d24fb819). دخلت فقط الملفات الجديدة بعده: `satellite_db.json` و`device_library.json` (188 ريموت) |
| `s4plus_remote.json` | تجربة صاحب التطبيق على جهازه | نعم | أماكن 2 و0 والقائمة وخروج ورجوع والألوان وباقي الأزرار المستنتجة مأخوذة من مقارنة ترتيب الأزرار بملف Hantarex في مجلد `IR_Plus` (شوف الملاحظة تحت)، بعنوان مختلف |
| [irdb](https://github.com/probonopd/irdb) | [irdb License](https://github.com/probonopd/irdb/blob/master/LICENSE.md) | لا، حتى الآن | الرخصة تشترط **قبل** الاستخدام فتح issue لإبلاغ المشروع، وتوفير حتى 3 نسخ مجانية عند الطلب. هذا قرار صاحب التطبيق |
| [lirc-remotes](https://github.com/probonopd/lirc-remotes) | لا يوجد ملف رخصة | لا | استخدم في وقت البناء فقط للتحقق من تصحيح بايتات `IR_Plus` (جهاز Starsat 120)، ولم يُنسخ منه شيء |
| [tv-remote](https://github.com/EngineerAhmedAbass/tv-remote) | لا يوجد ملف رخصة | لا يوجد كود منسوخ | مرجع لوصف بروتوكول G-MScreen فقط. التنفيذ هنا مكتوب من جديد |

## ملاحظة على الملف المرفق

المجموعات الست مصدرها ملفات أضيفت لـ Flipper-IRDB قبل commit الترخيص، فرخصة CC0 لا تغطيها صراحة.
دخلت لأن صاحب التطبيق طلب ذلك. **قبل بيع التطبيق** اسأل أصحاب Flipper-IRDB، أو احذف الملف. ونفس الملاحظة على الأماكن المستنتجة في `s4plus_remote.json`.

## ترتيب أوامر MENU

أشهر 20 أمر MENU المستخدمة في المستويات 3 إلى 5 محسوبة من الملف المرفق أولًا، ثم من ملفات CC0 وحدها.

## إضافة irdb لاحقًا

بعد فتح الـ issue المطلوب، شغّل السكربت بالخيار `--irdb <المسار> --accept-irdb-terms`.
في التجربة زاد عدد الأجهزة المضافة من 4 إلى 46. ويلزم وقتها إضافة هذا النص للتطبيق:

> Contains/accesses irdb by Simon Peter and contributors, used under permission. For licensing details and for information on how to contribute to the database, see https://github.com/probonopd/irdb

## ريموت التلفزيون على الواي فاي

مكتوب من جديد في `app/src/main/kotlin/app/matrixremote/wifi/Tv.kt`، ومفيش كود منسوخ. وصف البروتوكولات اتعرف من مشاريع مفتوحة:
[androidtvremote2](https://github.com/tronikos/androidtvremote2) وaiowebostv (Apache-2.0)، وsamsungtvws (LGPL، للمرجع فقط).
الاتصال بمكتبة [OkHttp](https://github.com/square/okhttp) برخصة Apache 2.0.

## الخط والأيقونات

- الخط مشتق من [IBM Plex Sans Arabic](https://github.com/IBM/plex) برخصة SIL OFL 1.1، واتغيّر اسمه الداخلي لـ "Remote Control Sans" لأن "Plex" اسم محجوز في الرخصة.
- الأيقونات من [Material Symbols](https://github.com/google/material-design-icons) برخصة Apache 2.0.

النصوص الكاملة داخل التطبيق في `licenses.txt`، من **الإعدادات ← التراخيص والمصادر**.
