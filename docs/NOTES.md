# Notes & fault ledger · دفتر الملاحظات والأعطال

Every fault, complaint or note the maintainer reports is recorded here in the same change that
addresses it. Read this file before starting work, so nothing reported earlier is lost between
sessions. Features and their acceptance state live in [`ROADMAP.md`](ROADMAP.md); this file is for
the reports behind them and for anything that is not a feature.

## Rules

- Add an entry for **every** report, even when it is small or turns out not to be a bug.
- One `###` section per report inside the release heading (`## 1.0.15`), newest release first.
- Every entry has a **Report**, a **Cause**, a **Fix** and a **Status** line.
- Status is one of: `Open`, `Fixed — needs device check`, `Fixed — verified`.
- Keep the reporter's words (Arabic or English) in **Report**; do not paraphrase a complaint away.
- When a fix ships, link the test or file that guards it, and say what was verified on a phone and
  what was not.
- Open entries stay visible here until they are fixed and verified, even if the roadmap item is
  already ticked.

## 1.0.49 — next (unreleased, 14 December 2026)

### «هل فهم الامر اني لا أريد toggles» — تصحيح: إضافة toggles لتشغيل وإيقاف الخدمات مطلوبة، وقاعدة منع الـ redirect لا تحل محلها
- **Report:** «هل فهم الامر اني لا أريد toggles "العناصر تعمل في مكانها دون " العكس تماما انا اريد إضافة toggles لتشغيل و إيقاف الخدمات»
- **Cause:** صياغة بند «العناصر تعمل في مكانها دون نقل إلى control panel» وعرض حالته بجانب بند الـ toggles قد تُقرأ خطأً كأن المطلوب إصلاح العناصر الموجودة فقط أو الاستغناء عن الـ toggles، بينما قصد الـ maintainer العكس تماماً: إضافة toggles جديدة لتشغيل وإيقاف الخدمات في الواجهة نفسها. بند الـ toggles نفسه معلّم `[~]` جزئياً أصلاً في الـ roadmap، لكن نصّ البندين لم يكن حاسماً في أن الـ toggles تُضاف ولا تُستبدل بالقاعدة العامة.
- **Fix:** وُضّح في هذا التغيير نصّا بندي «Every visible element works in place» و«Service start/stop toggle switches» في قسم yourPhones بـ`docs/ROADMAP.md`: الـ toggles تحكّمات تُضاف إلى بطاقات/صفوف الخدمات، وقاعدة منع النقل إلى control panel لا تحل محلها بل هي التي تفرضها عملياً. سُجّل هذا التصحيح هنا، وحُدّث دليل بند `TASK-001-25` في الـ ledger، وأُعيد التحقق من عدّادات الـ roadmap (`tools/roadmap-count.mjs --check`) وإعادة توليد `docs/status.json` بـ`tools/handoff.mjs` في نفس التغيير. لا تنفيذ ميزة في هذا التغيير؛ حالة البند تبقى `[~]` كما هي في الـ roadmap حتى يكتمل العمل ويتحقق على جهاز.
- **Status:** Open — clarification recorded (15 December 2026); toggle feature remains partial [~] in ROADMAP, no completion/device claim in this change.


### «صفحة control panel مازلت بحيرة جدا عند فتحها» + «عند التوجه إلى اسفل صفحة يتم تحديث الصفحة ويرجع المستخدم إلى نقطة البداية»
- **Report:** «صفحة control panel مازلت بحيرة جدا عند فتحها تأخذ وقت طويلا حتى تبدا في العرض» و«عند استخدام هاتف و تصفح control panel و التوجه إلى اسفل صفحة من قسم ما يتم تحديث الصفحة اليا لسبب ما و يرجع المستخدم إلى نقطة البداية في القسم».
- **Cause:** التمهيد كان ينتظر: سكربت i18n ‏(192KB) بلا `defer` وبلا مسار إنتاج أصلاً (404)، وتنفيذ ~9266 سطر قبل أول طلب حالة، و`refreshDockStrip` يطلق طلبات قبل المصادقة، و`settings` متسلسلة قبل أي رسم، و`paintWidgets` بـ await، وبوابة الكلاستر تؤخر `route()`. القفز للأعلى: `showPhoneTab` يستدعي `scrollIntoView` على شريط التبويبات في كل poll ‏(5s) في الهاتف، وكل poll يعيد بناء DOM بلا حفظ تمرير، و`visibilitychange` يعيد البناء فوراً بلا throttle، ومراقب تحديث النسخة يعيد تحميل الصفحة من أي تبويب.
- **Fix:** طلب حالة مبكر في `<head>` يوازي تحليل الملف، و`defer` للـ i18n مع مسار إنتاج حقيقي في `Dashboard.handle` (ETag)، وبوابة dock بشرط `authed`، و`settings` بالتوازي مع المحمّل، و`paintWidgets` بلا await، و`route()` فوراً دون انتظار الكلاستر، وكاش 3s لـ`/api/modules`، وفحص تحديث GitHub في الخلفية من `Updater.json` (`maybeCheckAsync` بدل `check` المتزامن). للقفز: الشريط يمرّر نفسه فقط و`renderPhone` بلا تمرير، حارس تحرير يوقف دورة الـ poll أثناء الكتابة، حفظ/استعادة `scrollY` حول المحمّل، throttle للعودة للتبويب، حماية `renderHa`/`drawChat`/`drawMcpChat` عبر `setHTML` وحفظ موضع المحادثة، ومنع إعادة تحميل مراقب التحديث خارج تبويب Updates، و`overscroll-behavior:none`. حُرست باختبارات phone-tabs/mobile-dashboard (تمرير الشريط، حارس التحرير، overscroll، defer).
- **Status:** Fixed — needs device check: الزمن الفعلي للفتح والتمرير الطويل على الهاتف يحتاجان تأكيداً بصرياً؛ الاختبارات الآلية خضراء (Node ‏294، وCI للـ JVM).

### «sidebar لا يظهر و لا يعمل على الهاتف… يغطي الشاشة لكن عناصره في الاعلى لا تظهر يظهر جزء فارغ… يحتوي على اشياء غير مفهومة في الأسفل» + صفحات غير متوافقة مع الهاتف
- **Report:** «sidebar لا يظهر و لا يعمل على الهاتف عندما اقوم بالسحب إلى اسفل محتوى في صفحة ما لا يمكن ان يتم التفاعل مع sidebar يغطي الشاشة لكن عناصره في الاعلى لا تظهر يظهر جزء فارغ منه . و ايضا يحتوي على اشياء غير مفهومة في الأسفل يجب تصحيحها» و«عدة صفحات غير متوافقة مع العرض على الهاتف (خروج عن هامش البطاقات و ترتيب الفقر غير منسق داخل البطاقات)».
- **Cause:** موضع تمرير `.nav` لم يُصفَّر أبداً فتفتح الدرج في منتصفه/أسفله، و`route()` يمرّر النافذة عبر `scrollIntoView` داخل الدرج المخفي؛ كتلة Recent والـ footer خارج المُمرِّر يضغطان الـ nav إلى شريط رفيع ويعرضان التوقيع وتعريف الجهاز ومنتقي اللغة على الهاتف؛ تحويل OLED pixel-shift على `#appView` يجعله حاوية للعناصر المثبتة (الدرج يذهب خارج الشاشة عند التمرير لأسفل)؛ قاعدتا safe-area تُغلَبان بقواعد لاحقة بلا specificity؛ و`overflow-x:hidden` على body يكسر sticky في بعض المحركات. وفي الصفحات: جدول AI usage وجدول التحويلات بلا غلاف تمرير، صفوف list بعرض ثابت ~430px، أكواد اقتران لا تلتف، JSON مقصوص، حوارات بلا تمرير داخلي، ومسافات بادئة فيزيائية بدل منطقية في RTL.
- **Fix:** تصفير تمرير الـ nav عند الفتح + تمرير داخل الحاوية فقط (`scrollNavTo`) + إلغاء قناع التلاشي العلوي على الهاتف؛ إخفاء التوقيع/الجهاز/حبة التحديث على الهاتف وتحديد Recent بـ `max-height:34dvh` مع تمرير مستقل؛ إيقاف pixel-shift على الشاشات الضيقة وإلغاء انتقاله فوراً عند فتح الدرج؛ إعادة قواعد safe-area والحشو السفلي للـ `main` في موضع يفوز بالترتيب؛ `overflow-x:clip` بدل `hidden`؛ رفع عتبة إخفاء Kiosk من 600px إلى 861px؛ إصلاح محدّدات RTL الميتة وزر الإغلاق؛ تغليف جدولي usage/التحويلات، CSS للتحويلات، تجاوز جوال لصفوف list، التفاف أكواد الاقتران، تمرير JSON، حوارات `dvh` مع تمرير داخلي، `padding-inline-start` للقوائم، و`overflow-wrap:anywhere` للفقرات. حُرست باختبارات mobile-dashboard الجديدة (تصفير التمرير، safe-area، إخفاء الأسفل، غياب المحدّدات الميتة).
- **Status:** Fixed — needs device check: الفتح/السحب على الهاتف الفعلي والـ RTL يحتاجان تأكيداً بصرياً.

### «لم يتم تصحيح خلل صفحة الموديلز opencode عند فتحها لا تتوقف عن اعادة التحميل» — الجولة الثانية (IR-001)
- **Report:** «اعيد و اكرر و الزمك ان تجد العطل و تصححه صفحة الموديلز opencode عند فتحها لا تتوقف عن اعادة التحميل (لا يمكن اكمال ادخال البيانات فتقوم باعادة التحميل اريد حل حقيقي تحقق من الخلل)».
- **Cause:** إصلاح الجولة الأولى لم يصل للسطح الذي يستخدمه الـ maintainer: `DashboardActivity.shouldOverrideUrlLoading` يحوّل كل تنقل رئيسي خارج اللوحة إلى المتصفح الخارجي، فمعالج `onReceivedHttpAuthRequest` لا يُستدعى عملياً للصفحة المفتوحة من اللوحة، ويبقى الاعتماد الوحيد على userinfo في نية الفتح (قد يُجرَّد في متصفحات كثيرة) فيدور حوار Basic. زائد: ويدجت الخدمات في Overview يفتح المنفذ عارياً بلا بيانات اعتماد، وبروكسي الكلاستر يسقط ترويسة `Location` من الردود المُعادة، وغياب fallback لكلمة المرور في المسار القديم أثناء نافذة الترقية.
- **Fix:** صفحات وحدات Basic على loopback تُحمَّل الآن داخل WebView اللوحة (قرار نقي قابل للاختبار في `PhoneSettings.isInternalModuleUrl` + `urlPort`)، ومطابقة حساب المصادقة بمنفّذ الصفحة الفعلي لا بالاسم، ونوافذ `target="_blank"` تُوجَّه لنفس الـ WebView عبر `onCreateWindow`؛ وزر Open في تطبيق الهاتف يفتح وحدات Basic داخل الـ WebView ويمنع الفتح العاري عند غياب كلمة المرور؛ ويدجت الخدمات يستعمل `modOpenUrl` ببيانات الوحدة الكاملة؛ إضافة `location` إلى ترويسات بروكسي الكلاستر المُعادة؛ و`legacyPasswordFile` كبديل قراءة عند غياب الملف الجديد. حُرست باختبارات `PhoneSettingsTest` (قرار التحميل الداخلي، المنفذ، loopback فقط) و`ModuleConnectionCoreTest` (fallback) واختبارات اللوحة.
- **Status:** Fixed — needs device check: افتح OpenCode من لوحة التطبيق ومن تطبيق الهاتف ومن ويدجت الخدمات ومن المتصفح (LAN وtailnet)، وادخل بيانات مزوّد، وانتظر دقيقة وبدّل التطبيقات: لا مطالبة ولا إعادة تحميل؛ ثم Clear data وأعد الفتح.

### «تحسين التحكم في قسم mcp يجب جعله منطقي مرتب و احترافي» + «قسم ai كارثي غير منظم تماما»
- **Report:** «اريد تحسين التحكم في قسم mcp يجب جعله منطقي مرتب و احترافي (انسخ من أفضل الواجهات المتوافرة الافكار ثم طبقها محسنة)» و«قسم ai كارثي غير منظم تماما يجي استخدام عدة وكلاء بعدة مهارات يجب تنسيقه و تحسينه باستخدام أفضل مهارات ui».
- **Cause:** MCP تمرير واحد يخلط إدارة الخادم وتوكنين متقاربي العنوان ومحادثة الوكيل ومجلد التطوير، بلا حالة ظاهرة ولا فلتر تدقيق. AI تمرير واحد: محادثة وروتينات وإشعارات ومحرك محلي وسحابة واستخدام في كتلة واحدة، وإدارة النماذج موزعة على خمسة أسطح، وخروج مبكر في `renderAi` يتخطى الاستخدام والنماذج المنزلة عند غياب دعم المحلي.
- **Fix:** تبويبات بنمط `phoneTabs` القائم: MCP ‏(Server / Clients & tokens / Tools / Agent / Audit log) مع شرائح حالة (مُشغَّل، سماح بالتغيير، عدد بانتظار الموافقة + شارة على تبويب Agent)، وفلتر تدقيق فوري، ونقل مجلد الهاتف لتبويب Agent؛ وAI ‏(Chat / Models / Providers / On this phone / Automation / Usage & API) مع فصل بطاقة المحلي/النماذج وإزالة عنوان Usage المكرر وتصيير الاستخدام والنماذج والخدمات بلا انتظار ومستقلة عن دعم المحلي. كل المعالجات والمعرّفات القائمة محفوظة.
- **Status:** Fixed — needs device check: الترتيب الجديد على شاشة الهاتف يحتاج مراجعة بصرية؛ الاختبارات الآلية خضراء.

### «التحكم في الاجهزة لم يتم استخدام المنطقة بتوفير تحكم جذري (حسب الصلاحيات)» + «لا يوجد زر toggle لاغلاق و تشغيل خدمات»
- **Report:** «التحكم في الاجهزة لم يتم استخدام المنطقة بتوفير تحكم جذري (حسب الصلاحيات،)» و«لا يوجد زر toggle باغلاق و تشغيل خدمات».
- **Cause:** مصفوفة الصلاحيات كانت تكذب: `mode()` يعيد PLAIN أولاً فيخفي المستوى الحقيقي، وتبديلات الشبكة مصنفة plain بينما مسارها الوحيد بلا امتياز فتح لوحة إعدادات، ولا ملصق لـ root، وبوابة الـ bulk ترفض هواتف الروت، وعمليات svc كانت Shizuku فقط حتى على هواتف الروت، وخدمات Overview بلا مفتاح تبديل للوحدة المالكة (أزرار أيقونات فقط).
- **Fix:** وضع `PANEL` صريح في `PhoneControlCore` للشبكة/نقطة الاتصال (يعمل الآن فقط بفتح الإعدادات) وترتيب المستويات الأقوى أولاً (root ثم Shizuku ثم owner ثم plain ثم panel)؛ ومسار موحّد `privilegedRun` في `PhoneControl` (root ثم Shizuku) لتبديلات الشبكة والشاشة وDND ولقطة الشاشة وbulk (نفس أوامر `svc`/`settings`/`pm`/`am`)؛ وفتح بوابة bulk للروت؛ وملصقا root/panel في الواجهة بترجمات en/ar/pt؛ ومفتاح تبديل في صفوف خدمات Overview يقود تشغيل/إيقاف الوحدة المالكة بنفس حوارات بطاقة الوحدة. حُرست باختبار `networkTogglesAreHonestPanelsWithoutPrivilege` الموسّع في `PhoneControlCoreTest`.
- **Status:** Fixed — needs device check: على هاتف Shizuku وعلى هاتف rooted يُتحقق أن التبديلات تعمل مباشرة بلا فتح الإعدادات، وعلى هاتف عادي أنها تفتح اللوحة بملصق «يفتح الإعدادات».

### «واجهة المودل لم يتم ترتيبها و تنظيمها… اعادة ترتيب الي حسب الحالة»
- **Report:** «واجهة المودل لم يتم ترتيبها و تنظيمها و توفير أفضل حل الترتيب و التنظيم و التنسيق و اعادة ترتيب الي حسب الحالة».
- **Cause:** التجميع حسب الحالة كان يعمل بلا مرشح فقط، والوحدة المشغَّلة ذات التحديث تُنزع من Running إلى Updates، وقائمة الأساسيات (core) بلا تجميع أصلاً، وبطاقتها تحمل تحكمين لنفس الفعل (مفتاح + زر Start/Pause) بملصقات مربكة.
- **Fix:** التجميع حسب الحالة دائم في تبويب الموديولز حتى مع البحث/الفئة، والـ core يُجمَّع Running/Needs attention/Stopped عند وجود حالة حية، والمشغَّلة تبقى في Running مع شارة التحديث على بطاقتها (Updates للمتوقفة ذات التحديث فقط)، وحُذف زر `modRunBtn` المكرر وبقي المفتاح وحده بمعنى واضح (تشغيل مستمر/إيقاف مستمر).
- **Status:** Fixed — needs device check.

### «للكونترول بانل يطلب كلمة المرور بمجرد الخروج. إضافة زر يسمح بحفظها لمدد معينة حسب الاعدادات»
- **Report:** نص البند الحرفي.
- **Cause:** جلسة ثابتة 24 ساعة في الخادم وكوكيز لكل عنوان (IP مقابل اسم Tailscale)، وزر «تذكّرني» غائب، وإعداد `sessionTimeoutHours` كان stub بلا أثر.
- **Fix:** إعداد مدة جلسة محفوظ في `Config` (افتراضي 24h، حتى 30 يوماً) في إعدادات الخادم، وخيار «أبقني مسجلاً» مع منتقي مدة (ساعة/24h/أسبوع/شهر) في نموذج الدخول؛ الجلسة تُنشأ بttl مختار مقيد بسقف 30 يوماً في `AuthSecurity`، والكوكيز دائمة فقط عند التذكّر، وجلسة تطبيق الهاتف تتبع نفس الإعداد. حُرست باختبار `rememberedSessionOutlivesTheDefaultAndCapsAtThirtyDays`.
- **Status:** Fixed — needs device check: سجّل الدخول بتذكّر 7 أيام، أغلق المتصفح وعد بعد دقائق؛ وبدون تذكّر تموت الكوكيز بإغلاق المتصفح. تنبيه: الكوكيز لكل عنوان، فالدخول عبر IP لا يغطي اسم Tailscale.

### «الكثير من البطاقات تأخذ الى control panel يجب تصحيحها و تحسين محتواها»
- **Report:** نص البند الحرفي، مع طلب داشبورد احترافي وإضافة ما يلزم لواجهة التطبيق.
- **Cause:** بطاقات الوحدات نفسها سليمة (`modOpenUrl`)، لكن ويدجت Modules في Overview صفوف صامتة، وويدجت الخدمات يسقط مواصفة الفتح (`open`) فيفتح المنافذ الخام، وصفوف الإعدادات (Tailscale/Tunnel/DNS) كلها تذهب لأعلى قائمة الموديولز `#modules` فيضيع المستخدم بين البطاقات.
- **Fix:** صفوف ويدجت Modules صارت روابط لبطاقة الوحدة (`#modules/mod-<id>`) مع أيقونة فتح حقيقية، وويدجت الخدمات يمرر المواصفة الكاملة عبر `modOpenUrl` (يصلح أيضاً مسار OpenCode العاري)، وصفوف الإعدادات تربط عميقاً لبطاقات الوحدات مع تمرير ووميض للبطاقة المستهدفة، وبطاقات الوحدات تحمل `id` و`scroll-margin` لذلك.
- **Status:** Fixed — needs device check.

### «يجب اكمال كل شيء في roadmap دون اي سؤال تحقق ثم نفذ» — موجة 1.0.49 الأولى: بوابة إصدار، مقاييس، تحقق تدقيق، إنقاذ IR-005
- **Report:** «يجب اكمال كل شيء في roadmap دون اي سؤال تحقق ثم نفذ» — أمر بإكمال الـ roadmap كاملاً (123 بنداً مفتوحاً/جزئياً عند الجرد) بوكلاء متخصصين متوازيين ومهارات مناسبة لكل خلل، مع التحقق.
- **Cause:** جرد الـ roadmap (أداة `roadmap-count`): 99 منتهٍ / 37 جزئي / 86 مفتوح. بنود «Review 15 December» كانت قابلة للإغلاق الآن (Desktop أُعيد تشغيله واكتملت أصول 1.0.48 الأربعة عشر، تجميد أسماء الأسرار موثق، عدّادات آلية موجودة)، وبنود أخرى برمجية بالكامل (بوابة اكتمال/توقيع الإصدار، مقاييس Prometheus، أمر تحقق التدقيق، خلفية إنقاذ IR-005)، بينما بنود أخرى برامج كاملة (نقل اللوحة لوحدات، محاكاة HA، حسابات MCP، واجهة التطبيق) تُنفذ على موجات.
- **Fix:** دُفع في موجة 1.0.49 الأولى (بوكلاء متوازيين بملكية ملفات منفصلة): خطوة تأكيد اكتمال الأصول وبصمة الموقّع `5dde3d13…` في `release.yml` و`desktop.yml` مع أداة `tools/apk-cert-sha256.py` (موثقة بـopenssl على 1.0.47/1.0.48)؛ و`docs/RELEASE-KEY.md`؛ و`tools/resume-guard.sh`؛ ودمج 6 PRs ‏Dependabot خضراء (#2/#3/#5/#6/#8/#35/#36) ورفع setup-java ‏v6 يدوياً وإغلاق #7 المتعارض؛ وendpoint ‏`GET /api/metrics` بنواة `MetricsCore` نقية؛ وأمر تحقق سلسلة التدقيق (endpoint + أداة MCP + زر لوحة)؛ وخلفية IR-005: لقطة آخر-معروف-جيد واستعادة، وتراجع dead-man ‏90 ثانية بمنبّه، و`cluster_status` كاملاً بأعمار آخر مشاهدة وآخر خطأ لكل عضو، وإعادة ربط المقابس عند تغيّر الواجهات (بما فيها VPN/tun) دون توسيع ثقة loopback، وحقول تحذير انتهاء مفتاح العقدة. أُدمجت تغييرات متزامنة من جلسة أخرى على الريموت (قسم المراجعة وقسم yourphones) بدل دهسها، مع إصلاح نمط بحث APK غير الموقّع في `verify-phase2.yml` (كان سبب فشل verify المتكرر). تحقق: Node ‏296 ناجح/1 متخطى محلياً، وبناء CI أخضر (checks بخطوتيه + apk + secrets) على رأس الموجة.
- **Status:** Fixed — needs device check: بنود الموجة برمجياً مكتملة ومؤكدة آلياً؛ يبقى التحقق على الجهاز (تسليم tun، حقول KeyExpiry، سلوك dead-man فعلياً، فتح OpenCode داخل التطبيق) وبنود البرامج الكاملة في الـ roadmap تُستكمل في موجات تالية دون إسقاط أي بند.

### موجة 1.0.49 الثانية: نقل التحديث الصامت، واجهة جولة الصلاحيات، واجهة التطبيق (toggles/صامت)، حصر run_command، جدولة النسخ
- **Report:** «يجب اكمال كل شيء في roadmap دون اي سؤال تحقق ثم نفذ» + «اكمل» — استمرار تنفيذ الـ roadmap كاملاً بوكلاء متخصصين متوازيين لكل قسم.
- **Cause:** بنود برمجية قابلة للإنجاز دون جهاز: اختيار نقل التحديث كان متناثراً بلا منطق موحّد قابل للاختبار، وجولة الصلاحيات بلا واجهة، وواجهة التطبيق بلا تبديلات خدمات ولا وضع صامت (قفل التطبيق كان موجوداً أصلاً فلم يُبنَ من جديد)، و`run_command` المقيّد بنطاق مشروع بلا حصر فعلي في الروابط، والنسخ الاحتياطي المجدول غائب، ومدخلات المحللات بلا اختبارات فساد.
- **Fix:** نواة `UpdateTransportCore` (سلّم المستويات، سياسة تنزيل، ترتيب طرح الكلاستر، تحقق APK المُجهّز) مربوطة في `Updater` مع حقل `transport` ومسارات حقيقية للمستويات المتاحة؛ واجهة جولة الصلاحيات في تبويب Phone → Permissions (بطاقة حية من اللقطة، تخطي مستمر، دلتا، مسح تحقق عبر نقاط موجودة، مسح منح تلقائي بتأكيد يسمي الأمر) مع مفاتيح en/ar/pt و11 اختباراً جديداً؛ واجهة التطبيق: صفوف تبديل لكل خدمة في ورقة Manage بنفس دلالات اللوحة، ووضع صامت يبوّب Notify وإشعارات التحديث (زر اختبار اللوحة ما زال يُرسل)، و13 مفتاح ترجمة ×3 لغات؛ وحصر `run_command`/`git` المقيّدين بربط مجلد المشروع فقط (`Alpine.confined`) مع تحديث دليل MCP؛ ومحرك جدولة نسخ (`BackupScheduleCore`: استحقاق، نطاقات، احتفاظ GFS ‏7/4/3) مربوط بمجدول الخادم وإعدادات القسم؛ واختبارات فساد مدخلات للمحللات النقية مع إصلاح نطاق منفذ AdGuard؛ وتثبيت كل إجراءات CI بالـSHA؛ وتصميم MISSION-003 واختبار تغطية يربط الـledger بالـNOTES. تحقق: Node ‏308 ناجح محلياً وبناء CI أخضر على الرأس.
- **Status:** Fixed — needs device check: مستويات النقل الصامت على جهاز فعلي، وسلوك الجولة والتبديلات والوضع الصامت في التطبيق، وحصر الأوامر فعلياً — كلها تحتاج هاتفاً؛ البرامج الكاملة المتبقية (قاعدة PR#24، نقل اللوحة لوحدات، محاكاة HA، حسابات MCP، ADB محلي) موثقة بنوداً مفتوحة/جزئية بلا إسقاط.

## 1.0.48 — 14 December 2026

### «تحسين محتوى واجهة yourphones» — واجهة الهواتف/الخدمات في التطبيق: تحكم فعلي في التطبيق بدل النقل إلى control panel
- **Report:** «اريد تحسين محتى واجهة yourphones على التطبيق حتى تسمح بتحكم أكبر و عرض أفضل و ادراج زر تشغيل و إيقاف خدمات (مع تنبيهات حسب الخدمة ) و توفير تقسيمات و تشعب واضح و تحكم واقعي للكلستر (يعرض مايدعمه الكلستر فعلا) العناصر الموجودة في الواجهة يجب أن تعمل و ليس تقوم بنقلي الى control panel. امكانية غلق التطبيق بكلمة مرور او pin .  اعادة بناء جذري للبطاقات حتى تدعم مختلف المهام و تعرضعها على التطبيق بدل الانتقال الى control panel. مع توفير بطاقة control panel. يجب حذف التكرار يوجد العديد من التكرار اكتشفه (في واجهة التطبيق ) دعم التعريب اكثر . دعم ازرار togel للتحكم في الخدمات . مع امكانية تحديد الخدمات التي تحتاج كلمة سر . و كذلك تنبيهات حسب الخدمة مع دعم تحكم في جميع الهواتف في الكلستر و الوضع الصامت (يعمل في الخلفية ينفذ جميع المهام دون ان يعرض اي اشعار)» — طلب إضافة هذه العناصر إلى الـ roadmap حتى يتم تنفيذها لاحقاً.
- **Cause:** طلب تحسين وإعادة بناء للواجهة، وليس عطلاً مثبتاً واحداً: حسب بلاغ الـ maintainer فإن عناصر الواجهة الحالية تنقل المستخدم إلى control panel بدل أن تعمل في التطبيق، وفي واجهة التطبيق تكرارات، والتحكم الحالي لا يعرض بالضرورة ما يدعمه الكلستر فعلاً. لم يُجرَ في تغيير التسجيل هذا جرد للواجهة الحالية (شاشات، بطاقات، عناصر تنقل فقط، تكرارات، قدرات كل هاتف والكلستر) ولا أي تنفيذ؛ ذلك الجرد هو أول خطوة تنفيذية لوكيل التطوير حتى لا تُبنى عناصر ميتة جديدة.
- **Fix:** لم يُنفذ بعد — سُجل في هذا التغيير فقط: قسم جديد في `docs/ROADMAP.md` بعنوان «App phones/services interface» بـ13 بنداً مفتوحاً `[ ]` (تحكم وعرض أفضل في التطبيق، عناصر تعمل في مكانها دون نقل إلى control panel، إعادة بناء جذري للبطاقات لتنفيذ المهام في التطبيق مع بطاقة control panel مستقلة، تقسيمات وتشعب واضح، حذف تكرارات واجهة التطبيق، toggles لتشغيل وإيقاف الخدمات، تحديد الخدمات التي تحتاج كلمة سر، قفل التطبيق بكلمة مرور أو PIN، تنبيهات حسب الخدمة، تحكم واقعي في جميع هواتف الكلستر يعرض ما يدعمه فعلاً، وضع صامت يعمل في الخلفية دون أي إشعار، وتعريب أوسع)، وبند تتبع `TASK-001-25` في `docs/EXECUTION-MASTER-LEDGER.md`، وإعادة توليد `docs/status.json` بـ`tools/handoff.mjs` في نفس التغيير. التنفيذ لاحقاً بوكيل التطوير.
- **Status:** Open — planned (roadmap only, 14 December 2026); لا ادعاء تنفيذ ولا تحقق على جهاز في هذا التغيير.

### «غير متوفر 1.0.48 ربما هناك خلل» — إصدار السلامة 1.0.48 لم يكن موجوداً بعد
- **Report:** «غير متوفر 1.0.48 ربما هناك خلل» — في صفحة الإصدارات لا يوجد 1.0.48، مع سؤال سابق: «اذا لحد الساعة لم يتم تصحيح مستعجل لخلل opencode الصفحة التي تعيد تحميل نفسها؟» (مسجل كاملاً تحت 1.0.47 كـ IR-001).
- **Cause:** لم يكن خللاً في التنزيل: `version.properties` بقي على 1.0.47، و1.0.48 كان هدفاً في خريطة الـ roadmap فقط (Safety: IR-005 + إصلاحات الأمان). الكود الشاحن (`fb1cf0f`: أمان حقل التوكن وعدّم تجاوز loopback لكلمة مرور اللوحة) والـ cores الثلاثة كانوا على `my-main` غير مُصدَرين، وبناء `my-main` كان أحمر أصلاً (انظر البند التالي) فلا tag ممكن.
- **Fix:** رفع النسخة إلى 1.0.48 (`VERSION_CODE=10048`)، ملاحظات `docs/releases/v1.0.48.md`، هذا القسم، وإعادة توليد `docs/status.json`؛ ثم وسم `v1.0.48` على رأس أخضر ليشغّل Release workflow. الإصدار يضم أيضاً إصلاح IR-001 (صفحة OpenCode) بعد أن كان خارج وسم 1.0.47.
- **Status:** Fixed — needs device check: الفحوصات المتبقية على جهاز موثقة في ملاحظات الإصدار (فتح OpenCode من اللوحة والتطبيق وبعد Clear data؛ حفظ توكن Tailscale فارغاً أثناء Running؛ وهاتف vivo V2109 غير reachable من شبكة الاختبار).

### «هناك تنبيهات في GitHub. خلل حدث» — سلسلة فشل CI: فهرس status.json أولاً ثم ترجمة/اختبارات Kotlin
- **Report:** «هناك تنبيهات في GitHub. خلل حدث» ثم «هناك اشعار بخلل ما أثناء البناء تحقق» — إشعارات فشل متكررة من Build على `my-main`.
- **Cause:** ثلاث طبقات تقديمية: (1) `adaa1993` قلب بندين في `ROADMAP.md` إلى `[x]` دون إعادة توليد `docs/status.json`، فسقط اختبار `the generator and the index agree` («Dashboard and helper tests») بينما نجح apk/secrets. (2) بعد الإصلاح ظهر خطأ ترجمة واحد: `Dashboard.permissionsTour()` استعمل `phoneControl` وهو متغير محلي داخل معالج الطلبات (سطر 306) فكان `Unresolved reference`. (3) ثم فشل ترجمة اختبارات الوحدة: `LivenessCoreTest` استعمل `typealias` متداخلاً داخل class (خاصية تجريبية)، وبعد إصلاحه فشل اختبار واحد من 703: `nextPendingReturnsFirstPending` نسي تعليم `OEM_AUTOSTART` فقاعدة الوصولية في `PermissionsTourCore.mark` رفضت كل الخطوات اللاحقة. وأثناء الربط وُجد خلل كامن رابع: peer يُرى أول مرة عبر miss كان يأخذ EWMA ‏0.0 فيفوز زوراً بـ«الأسرع».
- **Fix:** إعادة توليد `docs/status.json` عبر `tools/handoff.mjs` وتحديث عدّادات الـ roadmap في نفس التغيير (open ‏68→66)؛ ربط `AuditCore` بسجل MCP (حقول قديمة محفوظة + سلسلة hash وحجب أسرار)، و`LivenessCore` بترتيب مرشحي عناوين الكلاستر مع عينات RTT، و`PermissionsTourCore` بحقل `tour` حقيقي في `/api/phone/permissions`؛ إصلاح `PhoneControl(ctx)` المباشر؛ إزالة الـ typealias المتداخل؛ `ORDER.drop(2)` في الاختبار؛ وEWMA ‏+∞ للـ miss الأول مع اختبار `missFirstPeerDoesNotBeatSampledPeer`. تحقق: Node محلياً 292 ناجح/1 متخطى، وCI ‏run 49382726949 على `5375113b` ناجح بكل المهام (checks وفيه 703 اختبار JVM + lint، secrets، apk).
- **Status:** Fixed — verified: البناء الأخضر على `5375113b`؛ إشعارات GitHub القديمة الأحدث من هذا التاريخ تخص هذه السلسلة وقد أُغلقت بالدفعات التالية لها.

### «هناك اشعار بخلل ما أثناء البناء تحقق» — Release ‏1.0.48 فشل: «signing secrets are missing»
- **Report:** «هناك اشعار بخلل ما أثناء البناء تحقق» — إشعار فشل Release run ‏49385567462 على الوسم `v1.0.48`.
- **Cause:** خطوة `Build signed APKs` توقفت عند `test -n "$PHONE_SERVER_KEYSTORE_B64"` برسالة «signing secrets are missing». مسح الـ branding في `29c799c` غيّر fallback الأسرار في `release.yml` من `secrets.HOMEDROID_KEYSTORE_*` إلى `secrets.PHONESERVER_KEYSTORE_*`، بينما الأسرار الفعلية على GitHub ما زالت بالأسماء الأصلية `HOMEDROID_KEYSTORE_B64` و`HOMEDROID_KEYSTORE_PASSWORD` و`HOMEDROID_KEY_ALIAS` و`HOMEDROID_KEY_PASSWORD` (أُنشئت 2026-12-05؛ تحقق عبر API بقائمة الأسماء). قيم أسرار Actions لا تُقرأ عبر API فلا يمكن نقلها لأسماء جديدة دون إعادة إدخالها من الـ maintainer. في وسم 1.0.47 كان الـ fallback القديم موجوداً ولذلك نُشر ذلك الإصدار.
- **Fix:** أُرجع `|| secrets.HOMEDROID_*` كـ fallback أخير في الأسطر الأربعة في `release.yml` (الأسماء الجديدة تبقى أولاً)، وسُجلت الأسماء كمُعرّف محمي في `docs/BRANDING.md` (بند 13). ثم يُعاد تشغيل Release على نفس الوسم `v1.0.48` عبر `workflow_dispatch` (ملف الـ workflow من `my-main` المُصلَح، والكود من الوسم).
- **Status:** Fixed — needs CI check: بانتظار نجاح إعادة تشغيل Release ونشر الإصدار بأصوله.

## 1.0.47 — 14 December 2026

### «هناك خلل تحقق في GitHub» — فشل مهمة `verify` في PRs Dependabot (IR-007)
- **Report:** «هناك خلل تحقق في GitHub» — إشعار فشل من مهمة `Verify Phase 2` (job `verify`) على PRs #7 و#4 بعد تحديث فرعهما من `my-main`.
- **Cause:** بعد إضافة أبعاد النكهات (lite/full) في `app/build.gradle.kts`، تنزل الـ APKs تحت `app/build/outputs/apk/<flavor>/release/` وليس `app/build/outputs/apk/release/` (`release.yml` يبحث في الشجرة كلها، لكن `verify-phase2.yml` و`build.yml` بقيا على المسار المسطح القديم). فبعد `BUILD SUCCESSFUL` فشل أمر `ls app/build/outputs/apk/release/*.apk`، وبقي `APK` فارغاً، فألقى apksigner استثناء FileNotFoundException على مسار فارغ، ولم يطابق الخرج نمط «unsigned» المتوقع، فانتهت المهمة بـ`FAIL: unexpected` (job 151630576357، run 49283062586 على head الخاص بـ#7؛ ونفس الفشل على #4). فقط PRs التي تلمس `version.properties` أو `app/build.gradle.kts` أو `verify-phase2.yml` هي التي تشغّل هذا الـ workflow (مثل #7 و#4)، وهذا يفسر لماذا لم يظهر الفشل من قبل.
- **Fix:** `verify-phase2.yml` يبحث الآن عن الـ APK بـ`find app/build/outputs/apk -type f -name 'app-*-release.apk'` ويفشل بشكل صريح إذا لم يجد شيئاً، ويقرأ `versionCode` من `app/build/outputs/apk/*/release/output-metadata.json`؛ و`build.yml` يرفع الآن `app/build/outputs/apk/**/app-*-release.apk` مع `if-no-files-found: error` حتى لا يبقى artifact `phone-server-apks` فارغاً بصمت. منطق الخطوات المصححة مُجرَّب محلياً (حالتا وجود الملف وغيابه). مسار ذو صلة لم يُمس: `tools/camera-hardware-test.ps1` ما زال يتوقع مسار debug بلا نكهات — أداة Windows محلية تحتاج جهازاً للتحقق.
- **Status:** Fixed — needs CI check: بعد دفع هذا التغيير على `my-main` وإعادة `update-branch` لـ#7 و#4 يجب أن تنجح مهمة `verify`؛ راقب البناء التالي.

### فحص GitHub أحمر: فهرس `docs/status.json` تخلف عن مراجعة الـ roadmap (IR-006)
- **Report:** «يوجد خلل في GitHub تحقق» ثم «مزال هناك عدة اعطال في GitHub و اشعارات تخص فشل ما» — سلسلة إشعارات فشل من Build على `my-main`.
- **Cause:** من `0e91bce` (10:51Z) إلى `46621b7` (11:25Z) أضافت commits التوثيق أقساماً إلى `docs/ROADMAP.md` دون تشغيل `tools/handoff.mjs`، فبقي `docs/status.json` على لقطة ما قبل المراجعة. اختبار `tests/handoff.test.cjs` («the generator and the index agree») يعيد التوليد ويقارن، فسقط في كل بناء: #104–#108 و#110، وكلها في خطوة `Dashboard and helper tests` وحدها؛ `apk` و`secrets` نجحا. الفشل ليس في الكود ولا في الـ APK.
- **Fix:** أُعيد توليد `docs/status.json` على `46621b7` بـ`tools/handoff.mjs` (105 بنداً: 68 open + 37 partial) ودُفع في `2834f65`؛ وأُلغي البناء `#112` على `46621b7` قبل أن يصل إلى نفس الفحص كي لا يضيف إشعار فشل آخر. تحقّق محلي: `node --test tests/handoff.test.cjs` = 6/6 على شجرة `46621b7` بعد التوليد، وخطوة `Dashboard and helper tests` في Build #113 نجحت.
- **Status:** Fixed — verified: Build #113 على `2834f65` نجح في خطوة الاختبارات؛ بقية المهمة (`Unit tests and lint` و`Build APKs`) قيد التشغيل عند كتابة السطر. البلاغات الأقدم في GitHub (v1.0.45/v1.0.46 وDesktop وrepo آخر) تاريخية ولا تخص هذا الفشل.

### «هل تم إصلاح إعادة تحميل صفحة OpenCode في المتصفح؟» (IR-001)
- **Report:** «هل تم اصلاح خلل اعادة تحميل صفحة opencode module داخل المتصفح» — صفحة OpenCode تعيد تحميل نفسها بعد إدخال بيانات الدخول، وتفتح وتغلق عدة مرات.
- **Cause:** لم يتغيّر السبب الجذري عن IR-001: الخادم يطلب HTTP Basic على كل مسار (`401` + `WWW-Authenticate: Basic realm="Secure Area"`؛ `?auth_token=` وBearer يعيدان 401 أيضاً)، ورابط اللوحة لا يحمل بيانات الدخول، و`/var/lib/opencode/password` كُتب من جديد 14 ديسمبر 11:00:10Z بعد أن كان مجلد البيانات مفقوداً، فبيانات الدخول المحفوظة في المتصفح صارت قديمة. أُضيف دليلان: (1) في Chromium 1.19.6 ببيانات صحيحة لم يحدث أي إعادة تحميل: طلب تنقّل واحد، صفر 401، و`performance.navigation.type=0`؛ حدثا `framenavigated` هما تنقّل SPA (`history.length=2`) لا reload. (2) العميل نفسه يستدعي `window.location.reload()` مرتين فقط: ترحيل `settings.v3.newLayoutDesigns` و`platform.restart`؛ على ملف تعريف جديد يظهر تحميلان سريعان (~0.4s) ثم يستقر، وقد يُقرأ ذلك كـ«فتح وإغلاق» في تبويب خاص/داخل تطبيق.
- **Fix:** شُحن في هذا التغيير: (1) كتالوج OpenCode يعلن `"open": {"scheme": "http", "auth": "basic"}`، وأُضيف `GET /api/modules/<id>/open` يعيد 302 إلى رابط الوحدة الحقيقي مع حساب `connection` في userinfo، فيحمل أول طلب HTTP Basic بلا حوار وبلا 401؛ زر **Open** في اللوحة يستخدم هذا المسار، وغيره من الوحدات يبقى على رابطه المباشر. (2) زر **Open** في تطبيق أندرويد يضيف نفس الحساب إلى الرابط، و`DashboardActivity.onReceivedHttpAuthRequest` يجيب من الكتالوج إذا حُمّلت صفحة Basic داخل WebView. (3) انتقلت كلمة مرور OpenCode إلى `/var/lib/opencode-credentials/password` خارج مجلد البيانات، مع ترحيل تلقائي من `/var/lib/opencode/password` في install وrun، فلم يعد **Clear data** أو تحديث الوحدة يدوّرها ويطرد الجلسات المحفوظة. حُرست باختبارات: `ModuleOpenCoreTest` (بناء userinfo وترميز `:@%`)، `AppsTest` (المسار والترحيل)، و`dashboard-redesign` (رابط Open للوحدة Basic مقابل رابط مباشر لغيره)؛ Node 292 نجاح / 1 متخطى. وأُثبت في Chromium أن 302 إلى رابط فيه userinfo يصل 200 وBasic من أول طلب.
- **Status:** Fixed — needs device check: نجحت اختبارات Node محلياً (292/293) وبناء CI #115 على `9b4124b` بكل مهامه (`checks` و`secrets` و`apk`). يلزم فتح OpenCode من اللوحة ومن التطبيق على الهاتف والتأكد أن الصفحة تبقى بعد الدخول، ثم فتحها بعد **Clear data** للتأكد أن الجلسة المحفوظة لا تُطرد.

### طلب مدخل موحّد (Caddy ثم nginx اختيارياً) وkeep-alive لأسرع عقدة
- **Report:** تحديث ثالث في الـ roadmap (14 ديسمبر) يطلب مدخلاً موحّداً لكل هاتف: Tailscale Serve 443 → Caddy على منفذ عالٍ → اللوحة وMCP ووحدات المودلات، مع صحة upstreams وحدود معدل وسجلات تغذي التدقيق؛ وnginx اختياري لحالات TCP فقط، إضافةً إلى cluster keep-alive يتذكر RTT لكل مرشح ويعيد استخدام اتصالات TLS.
- **Cause:** الوصول اليوم ينشر كل هاتف مباشرة ويجرب مرشحي العقدة بالترتيب وبمصافحة TLS جديدة لكل نداء، فلا يوجد مدخل واحد ولا ذاكرة لسرعة المسار. الطلب توسعة معمارية تحت MISSION-003، وليس خللاً.
- **Fix:** لم يُنفذ بعد — سُجل في `ROADMAP.md` كقسم مستقل ببندين `[ ]` (1.1)، ويستفيد من `ps-domains.caddy` و`Ha.watch` الموجودين. أُعيد توليد `docs/status.json` في نفس الـ commit كي لا يفشل اختبار الاتساق.
- **Status:** Open — planned for 1.1; لا ادعاء تنفيذ.

### طلب إعادة بناء MCP: حسابات وصلاحيات، تدقيق حي، قوالب جدار ناري، ADB محلي
- **Report:** تحديث ثانٍ في الـ roadmap (14 ديسمبر) يطلب تحويل MCP من كلمة مرور واحدة وتوكنات محدودة النطاق إلى حسابات: كل متصل حساب، وكل توكن يتبع حساباً، مع تدقيق حي قابل للتصفية، وقوالب جدار ناري، وADB محلي مدمج بلا حاسوب.
- **Cause:** الطلب ليس خللاً بل توسعة برمجية كبيرة: نموذج الحسابات والأدوار، ومصفوفة نطاقات v3، ولوحة تدقيق SSE، وواجهة MCP معادة البناء، وقوالب الجدار الناري، واقتران ADB لاسلكي. كلها مخططة 1.1 وتحت MISSION-003 وسياسة DENY العام، وتستند إلى إصلاح IR-005 وسد ثغرة loopback قبل توسيع الثقة.
- **Fix:** لم يُنفذ بعد — سُجل في `ROADMAP.md` كقسم مستقل بخمسة بنود `[ ]`، ولا يغيّر نطاق 1.0.47 المنشور. أُعيد توليد `docs/status.json` بعد إضافته كي لا يفشل اختبار اتساق الفهرس.
- **Status:** Open — planned for 1.1; لا ادعاء تنفيذ.

### مسح مفتاح Tailscale من إعدادات التطبيق يقطع الاتصال البعيد (IR-005)
- **Report:** تحديث في الـ roadmap (14 ديسمبر) يسجّل حادثة هاتف vivo V2109: حُفظ حقل auth-key فارغاً في إعدادات التطبيق، فمُسح المفتاح وشُغّل `tailscale up --reset` بلا مفتاح، فخرجت العقدة المدمجة `phone-server-s` من الشبكة وبقي الهاتف على LAN فقط بلا DDNS ولا subnet route ولا مسار عبر تطبيق Tailscale الرسمي.
- **Cause:** سطحان يختلفان في معنى الحقل الفارغ: `Dashboard.kt` يحفظ المفتاح القديم عند الفراغ ولا يمسحه إلا بـ`clearAuthKey`، بينما `SettingsActivity.kt:441` يكتب `key.value.trim()` دائماً، و`Tailscale.kt:69-71` يحذف ملف المفتاح ويضيف `--reset` في كل تطبيق. لا يوجد watchdog يعيد آخر إعداد شبكة ناجح إذا قطع الإعداد الجديد آخر مسار بعيد.
- **Fix:** لم يُصلح بعد — هذا تسجيل مراجعة الـ roadmap بعد وسم 1.0.47. الخطة في `ROADMAP.md` و`IR-005` و`TASK-001-22` ضمن 1.0.48: الفراغ يعني «بلا تغيير» في كل الأسطح مع إجراء مسح صريح وتأكيد مزدوج؛ `tailscale set` بدل `--reset` أثناء Running؛ dead-man rollback بعد 90 ثانية؛ ومنطق قرار قابل لاختبار JVM. (هذه هي FINDING-008 في الـ ledger.)
- **Status:** Open — fix planned for 1.0.48; الـ 1.0.47 بُنيت من وسم سابق لهذا القسم بدقيقة واحدة.

### «هل يمكن تنفيذ محتوى roadmap كاملا في النسخة القادمة. نفذ»
- **Report:** طلب تنفيذ كل بنود [`ROADMAP.md`](ROADMAP.md) في الإصدار القادم، بعد سؤال عن دور الـ roadmap وما هو مبرمج فيه. اختير خيار «محاولة الكل في إصدار واحد».
- **Cause:** الـ roadmap ليس قائمة مهام جلسة واحدة: فيه 50 بنداً غير مكتمل تتراوح بين سطر واحد (تحديث اعتماد) وبرامج كاملة تحتاج أسابيع وتحققاً على جهاز (HA حقيقي، مركز تحكم الهاتف، نظام تصميم، أدلة موحّدة). تنفيذها كلها في بناء واحد يعني إما وعوداً غير متحققة أو كسر ما يعمل. لذلك نُفِّذ ما يمكن إثباته الآن، وأُعيد تحديد نطاق الباقي صراحةً في الـ roadmap نفسه بدل تركه صامتاً.
- **Fix:** **شُحن في 1.0.47:** فتح واجهة كل وحدة عبر عنوانها الحقيقي (`ModuleOpenCore` + كتلة `open` في الكتالوج، AdGuard HTTPS 8443 واسم الـ tailnet) — بند كان مفتوحاً؛ حصر توكنات MCP في مشروعها على مستوى القرص (`Projects.dir` يرفض مجلداً رمزياً يخرج عن مساحة العمل، `search` لا يعبر symlink، وREADME المحصور يمر عبر `Projects.read`، مع اختبارات `ProjectsCoreTest`)؛ `serde_json` 1.0.157 بدل 1.0.154 (RUSTSEC-2026-0649/0650/0659، والفحص عبر OSV API) مع `cargo audit` في CI (بعد أن فشل `rustsec/audit-check` بلا صلاحية `checks: write`)؛ تقوية CI (فرع `my-main` صار يطلق البناء، وDependabot يجمع حزم `gomod` في PR واحد لكل وحدة، و`cargo` مستثنى بقرار موثّق لأن رسم `windows` لا يحلّه Dependabot)؛ توثيق تجاوزات Go وتثبيت `pkg/sftp` v1.13.13 في `native/sshd/go.mod` (GO-2026-7077 مُصلح)؛ وGitleaks في CI مع `.gitleaks.toml` (فحص محلي 8.30.1: لا تسريبات). **بقي مفتوحاً بنطاق معلن:** تجاوز loopback لكلمة مرور اللوحة (يحتاج تغيير WebView وتحققاً على الجهاز)، ربط `run_command` المحصور بالمشروع فقط، وتثبيت كل action بـ SHA. (حصر المشروعات هو FINDING-006، وسلسلة التوريد هذه FINDING-007 في الـ ledger.) **أُعيد تحديد نطاقه:** برامج HA الكاملة ومركز تحكم الهاتف ونظام التصميم والأدلة الموحّدة وDock 2.0 — لا تُسلَّم في إصدار واحد؛ مكانها 1.1/1.2 كما هو مكتوب، وتبقى ظاهرة بعلامة `[~]` لا تُحذف.
- **Status:** Fixed — needs device check للبندين المرئيين (رابط AdGuard داخل التطبيق، وأسماء AdGuard في الإحصاءات)؛ والباقي موثّق في الـ roadmap والـ ledger بلا ادعاء إنجاز. نُشر الإصدار `v1.0.47` في 14 ديسمبر 10:35Z مع 14 أصلاً (كل APKs + Desktop + llama + SHA256SUMS).


### AdGuard Home «لا يعمل»: الصفحة لا تفتح
- **Report:** «تحقق من الجهاز لماذا Adguard home لا يعمل» — the AdGuard Home card/page does not open.
- **Cause:** AdGuard is healthy and resolving (567 queries, 55 blocked, two filters with 204 147 + 6 540 rules, DoT serving the valid `phone-server-p.tail3d28bc.ts.net` certificate), but its admin UI moved to **HTTPS 8443** when TLS was enabled, while `apps.json` still advertises `"port": 3000`. `appUrl(port)` and the native app build `http://<host>:3000`, and 3000 is not bound at all now, so the link is dead. Two further traps: the certificate is only valid for the tailnet name (opening `https://<lan-ip>:8443` warns), and the phone's LAN address changed to `10.113.28.166` (the old `192.168.1.5` is unreachable), so any saved LAN link is stale. Tracked as `IR-003` / `FINDING-004`.
- **Fix:** كتالوج التطبيقات صار يسمح بكتلة `open` لكل وحدة (`scheme`, `port`, `host`, `config`). AdGuard يعلن `scheme: "auto"` و`config` يشير إلى `AdGuardHome.yaml`، و`ModuleOpenCore` يحلّ `auto` عبر `AdGuardEndpointCore`: مع TLS يفتح `https://<MagicDNS>:8443`، وبدونه يبقى `http :3000` — أي أن الرابط يتبع إعداد المستخدم بدل تخمين ثابت. `host: "tailnet"` يعني اسم MagicDNS لأن الشهادة صادرة له؛ و`appUrl()` في اللوحة، وورقة **Connection details** (التي تعرض الرابط الكامل)، و`AppsActivity` في التطبيق كلها تستخدم نفس الحل. اختبارات `ModuleOpenCoreTest` تغطي TLS مفعّل/مغلق، واسم الـ tailnet، وعنوان IPv6، والمنفذ غير الصالح.
- **Status:** Fixed — needs device check: الرابط الآن `https://phone-server-p.tail3d28bc.ts.net:8443` من أي جهاز على الـ tailnet (تحقّقنا سابقاً أنه يرد 302 إلى صفحة الدخول). يبقى التأكيد من داخل التطبيق على الهاتف أن زر **Open** يفتح الصفحة بلا تحذير شهادة.

### أسماء الأجهزة لا تظهر في AdGuard: العناوين `127.x` بدل الأسماء
- **Report:** «ملاحظة لم يتم تمرير اسم الجهاز الذي قام بالاستعلام على Adguard home كان سابقا يعمل و يجلب الاسماء الان اصبح لا يعمل … 127.72.53.126 … 127.109.146.1 … تحقق و أوجد حل دائم»، ومعها «العنوان من tailscale هو 100.72.53.126 وليس 127.72.53.126».
- **Cause:** رقمان مختلفان لسببين مختلفين. (1) مهمة التسمية كانت تنادي `http://127.0.0.1:3000`، وبعد تفعيل TLS انتقلت واجهة الإدارة إلى `https://…:8443`، ففشل كل نداء `clients/add|update` و`rewrite/add`، وما زالت `/control/clients` تعيد `clients: null` — أي أنه لا اسم جهاز واحد مسجّل. (2) `127.72.53.126` ليس عنوان Tailscale خاطئاً: tailscaled المرقّع يتصل بـ AdGuard من عنوان loopback مشتق من عنوان العميل (`100.72.53.126 → 127.72.53.126`، في `native/patches/tailscale-local-port-map.patch`، `homedroidClientLoopback`)، لأن Android لا يستطيع ربط `100.64.0.0/10` كمصدر. AdGuard يرى الـ loopback، والاسم يأتي من مهمة التسمية؛ وبما أنها فشلت، لم يبقَ في الإحصاءات إلا العنوان الخام. Tracked as `IR-004` / `FINDING-005`.
- **Fix:** `AdGuardEndpointCore` يقرأ إعدادات AdGuard نفسها (`http.address`, `tls.enabled`, `tls.port_https`, `tls.server_name`) ويعيد العنوان الحقيقي؛ و`AdGuardClients` يستخدمه في كل نداء، ويتحقق من شهادة TLS مقابل اسم الـ tailnet المكوَّن بدل تعطيل التحقق. سجل المهمة يذكر العنوان وأي فشل HTTP. اختبارات `AdGuardEndpointCoreTest`.
- **Status:** Fixed — needs device check: بعد تثبيت بناء 1.0.47 يجب أن تكتب مزامنة الـ 15 دقيقة `AdGuard names on https://127.0.0.1:8443: … added` وأن تسرد `/control/clients` الأجهزة، ثم يعرض سجل الاستعلامات الأسماء بدل `127.x`. تحويل `100.x → 127.x` يبقى بالتصميم.

### البناء صار أحمر: خطأ صياغة في `Mcp.kt` و11 اختباراً قديماً
- **Report:** أول بناء يدوي لـ `my-main` فشل في `:app:compileFullReleaseKotlin` عند `Mcp.kt:260`، وفي خطوة `Dashboard and helper tests` (11 من 293).
- **Cause:** قوس زائد في فرع `GET /api/mcp/tokens` وضع `.put("scopes", …)` خارج `JSONObject()`، فلم تترجم Kotlin التطبيق أصلاً. وبعد إصلاحه ظهر فشل ثانٍ في `:app:compileFullDebugUnitTestKotlin`: ملفّا `ClusterCommandsCoreTest` و`McpScopedTokenTest` يكتبان رسالة التأكيد بالمعامل الثاني (ترتيب JUnit 5، مثل `assertTrue(condition, "message")` و`assertNull(value, "message")`)، بينما `junit:junit:4.13.2` يطلب `assertTrue("message", condition)`، فرفض المترجم كل تلك النداءات. وبعد نجاح الترجمة سقط اختبار واحد في التشغيل (`642 tests, 1 failed`): `jsonRoundTripsAllFields` كان يمرّر `ScopedToken.json()` — وهي واجهة العرض التي تُخفي الـ hash وتُظهر `hint` فقط — إلى `fromJson` الذي يشترط `hash`، فيعيد `null` وينفجر `!!`. الاختبار كان خاطئاً لا المنتج: التخزين يكتب hash في `Config.setScopedTokens`. والاختبارات أيضاً كانت قد تقادمت عن الكود: إعادة تسمية الثيمات `homedroid-* → ps-*`، ومقارنة كائنات من realm آخر بـ `deepStrictEqual`، وإضافة `style` إلى شارة النطاق، وتحوّل حالة التحديث المجهولة إلى زر ghost، وتغيّر عقد الإصدار (لم يبقَ فيه zip سطح المكتب)، وmock كان يضيف `read` بدل اشتراطها.
- **Fix:** إعادة `.put` داخل الباني؛ تحويل كل رسائل `assertTrue/assertFalse/assertNull/assertNotNull` في الملفّين إلى ترتيب JUnit 4 (الرسالة أولاً)، وتصحيح `assertEquals` الذي كان يقارن الرسالة بالمسار؛ وجعل اختبار الدورة يستخدم شكل التخزين (مع `hash`) ويؤكد أن واجهة العرض لا تسرّبه؛ تحديث اختبارات الواجهة إلى المنتج الحالي، وجعل mock يطابق `McpCore.normalizeScopes` (read مطلوبة وغير المعروف يُسقط)، وإتاحة بدء الـ fixture بلا Shizuku. المجموعة الآن 292 ناجح و1 متخطى (Windows فقط).
- **Status:** Fixed — verified: `node --test tests/*.test.cjs` = 293 tests، 0 failures؛ فحص CI الثاني (`49250499606`) كشف خطأ ترتيب JUnit 4، والثالث (`49251865637`) كشف اختبار الدورة، وأُصلحا؛ التشغيل الرابع `49254237525` على `e89781d` نجح بالكامل: `checks` و`apk` كلاهما success. ثم نجح `9ee6904` بالكامل أيضاً: `Build` (`49259497903`) = `checks` + `secrets` + `apk` success، و`Desktop` (`49259497939`) = `check` + `check-windows` success بعد استبدال `rustsec/audit-check` بـ `cargo audit`.

## 1.0.46 — 14 December 2026

### The OpenCode page opens and closes several times
- **Report:** «صفحة opencode في phone server تفتح وتغلق عديد المرات» — opening OpenCode from Phone Server shows the page and it goes away, repeatedly.
- **Cause:** the module page is Basic-auth protected and nothing carries the credential to the surface that opens it: `dashboard.html` links `http://<host>:<port>` with `target="_blank"` (`appUrl`), and the Android WebView has no `onReceivedHttpAuthRequest`, so the page cannot answer the 401 prompt; on top of that the stored login is stale whenever a module update cleared `/var/lib/opencode`. Proven in code and from the live API (`401` + `WWW-Authenticate: Basic`); the exact on-screen sequence is not machine-observed because this environment has no screen capture. Tracked as `IR-001`.
- **Fix:** planned — one-tap open (a short-lived single-use URL, or a same-origin proxy path, for modules with a `connection` block, audited) and an `onReceivedHttpAuthRequest` in the app WebView fed from the same loopback endpoint, plus tests; no server code changed yet.
- **Status:** Open — needs a device check once the fix lands: tap Open on the OpenCode card and confirm the page stays.

### OpenCode loses all its data when the module is restarted
- **Report:** «الـ opencode عند إعادة تشغيل المودل يفقد كل البيانات».
- **Cause:** restarts are not destructive — two in-situ restarts kept `/var/lib/opencode` (password hash, `opencode.db`, a marker file) unchanged; the wipe comes from the explicit clear-data/install path, whose job log reads `Clearing data of OpenCode / Deleting /var/lib/opencode`, which rotates the password, drops every session and invalidates saved browser logins. Tracked as `IR-002` / `FINDING-003`.
- **Fix:** planned — keep `/var/lib/opencode` across update, make clear-data a separate confirmed action that names what is lost, and never clear on update; no installer code changed yet.
- **Status:** Open — needs a device check: read `/var/lib/opencode` before/after a real update (not a clear-data) and confirm the password and sessions survive.

### `GET /api/config` answers with the dashboard HTML instead of JSON
- **Report:** found while auditing the OpenCode page: a request for config returns a page, not a configuration.
- **Cause:** the route is not registered in `Dashboard.kt`, so the request falls through to the SPA handler and returns `200` + `text/html`; every other audited route (`/api/health`, `session`, `provider`, `model`, `location`, `skill`, `agent`, `command`, `mcp`) answers JSON. Any client that trusts the `200` parses HTML as config and fails silently. Tracked as `FINDING-002`.
- **Fix:** planned — implement the endpoint or answer `404` with a JSON error; a test must pin the refusal.
- **Status:** Open — reproduced live on 1.0.45/1.0.46 module 1.19.6.

### A module's web UI cannot be opened authenticated from the app
- **Report:** security/usability audit (14 December 2026): the OpenCode card's Open link goes to the module port with no credentials, and the app's WebView cannot answer a Basic-auth challenge.
- **Cause:** `appUrl(port)` builds a plain `http://host:port` link opened with `target="_blank"`; `DashboardActivity.shouldOverrideUrlLoading` hands non-dashboard URLs to the system browser and the app defines no `onReceivedHttpAuthRequest`; the loopback dashboard session is not transferable to a module port. Tracked as `FINDING-001`.
- **Fix:** planned — mint a single-use, short-lived module URL (or proxy the module through the dashboard origin) and pass the same session to the WebView; audit every open.
- **Status:** Open — fix planned for 1.0.47.

### HA Rollback button turned HA off instead of restoring
- **Report:** the HA **Rollback** button on the dashboard did nothing useful — it silently switched the app's HA off and there was no restore path.
- **Cause:** `POST /api/ha {id, rollback: 1}` fell through to the `setHa(id, false)` branch in `Dashboard.kt`; no code ever read a snapshot back.
- **Fix:** a real `rollback` branch calls `HaReplication.restoreLatest(id)`, which restores the newest local snapshot with every chunk decrypted and hash-verified before `HaReplicationCore.apply` rewrites files; it records a `rollback` timeline event and writes an audit line (`ha.rollback`).
- **Status:** Fixed — needs device check: press Rollback on an HA app with snapshots on the phone and confirm the files come back.

### Witness failover controls were server-side no-ops
- **Report:** setting failover to «witness» and choosing a witness phone had no effect on lease decisions.
- **Cause:** `HaLeaseCore.Input.witnessTerm` was never populated — the dashboard sent `{witness, witnessPhone}` but `Dashboard`/`Ha` never mapped them to `Config`, so `decide()` always saw 0.
- **Fix:** new `Config.haWitness`/`haWitnessPhone`, wired through `POST /api/ha` into `Ha.decide` (`witnessTerm = cfg.haPeerTerm(id, witnessPhone)`), and reported by `GET /api/ha` (`witnessPhone`, `witnessEnabled`). A per-app numeric `failover: 1` no longer overwrites the global mode string.
- **Status:** Fixed — needs device check: set witness mode with a witness phone and watch the lease timeline.

### Audit log covered only MCP calls; Shizuku exec had no allowlist
- **Report:** security audit (14 December 2026): dashboard and cluster actions left no audit trail, and anything could ask `ShizukuBridge.exec` for any command.
- **Cause:** `record()` was private to MCP tool runs; `ShizukuBridge.exec` took an arbitrary command string.
- **Fix:** `Mcp.auditEvent` is now public and used for `token.create/update/revoke`, `ha.rollback` and every cluster `quick:<id>` run; shell execution is only reachable through the fixed `ClusterCommandsCore` catalog (one allowlisted command per action, timeout, gated on `granted()`).
- **Status:** Fixed — verified by `tests/dashboard-mock.test.cjs` (audit lines for quick actions and token events); device check: run a quick action from a paired phone.

### StorageCoreTest failed and blocked the 1.0.45 release
- **Report:** the v1.0.45 Release CI run failed in `:app:testFullDebugUnitTest` — 618 tests, 2 failed (`StorageCoreTest.moduleBindsPutPrimaryAtPhoneMount`, `safeDirNameIsFolderSafe`).
- **Cause:** `safeDirName` lowercased everything and mapped other characters to `_`, while the test (added with the storage bridge) expects `SD Card 1` → `sd-card-1` and `0032-C5D5` kept uppercase.
- **Fix:** `safeDirName` keeps FAT volume serials (`XXXX-XXXX` hex) in canonical uppercase and collapses other runs to `-`; both tests pass. The v1.0.45 tag was moved to include the fix (no release had been published from it).
- **Status:** Fixed — verified in CI (Release run green after the tag move).

### The public site README still linked v1.0.17 downloads
- **Report:** `site/README` download links pointed at an old release tag.
- **Cause:** the version-stamping normally happens on the `docs/release-<tag>` branch via `tools/release-docs.mjs`; that branch/PR step had not run for recent tags.
- **Fix:** the Release workflow's docs step re-stamps the site on each `v*` tag into a `docs/release-<tag>` branch; the `docs/release-v1.0.45` branch was merged as PR #25 on 14 December 2026, so `README.md`/`site/` now point at v1.0.45 (and will be re-stamped to v1.0.46 by its release-docs run).
- **Status:** Fixed — verified: PR #25 merged; check again after v1.0.46 publishes that the links moved to v1.0.46.

## 1.0.45 — 13 December 2026

### AdGuard Home named clients: HTTP 400 on clients/add — root-caused and fixed
- **Report:** «not fixed» — AdGuard's *Top clients* still show `127.78.145.66`, `127.109.146.1`, `127.72.53.126`; the sync logged `0 registered, 6 failed (last HTTP 400)`.
- **Cause:** Alpine edge now ships AdGuard Home **v1.0.0** (the `apk` update driver), and its `POST /control/clients/add` rejects a client whose **name or IP another persistent client already uses** — HTTP 400 `another client uses the same name/IP` (`internal/client/index.go clashes()`). Phone Server only skipped known *ids*, so a device whose tailnet address moved (new synthetic `127.x.y.z`) but whose name was already registered failed on every add. A blank peer name would 400 with `empty name` too.
- **Fix:** the sync now plans every write up front (`AdGuardClientsCore.planClientActions`): a known id is skipped, a known **name** is updated in place via `POST /control/clients/update` with the merged ids, everything else is added; peer names are sanitized and never blank (`clientName`). `AdGuardClientsCoreTest` covers add/skip/update, idempotence and non-IPv4 peers.
- **Status:** Fixed — needs device check: restart AdGuard Home on the phone and confirm `/control/clients` lists one named client per tailnet device and the job log shows `added/updated` with no HTTP 400.

## 1.0.36 — 11 December 2026

### Running services and modules were not at the top
- **Report:** «اريد اضافة ترتيب حسب الحالة حتى يظهر services أو المودل المشغل في الاعلى».
- **Cause:** `GET /api/services` returned daemons in definition order, the Overview services list rendered that order as-is, and the Modules page only grouped installed apps when nothing was filtered — core modules and filtered lists stayed alphabetical.
- **Fix:** one order in `StateOrderCore.kt` (running → starting → backoff/error → stopped → not installed, then name) applied to `/api/services`, `/api/modules` and the Overview services list; the Modules page groups **Running → Needs attention → Updates → Stopped** and has **Sort: Status (running first) / Name / Category** (localised EN/AR/PT). `StateOrderCoreTest` and `tests/module-sort.test.cjs` guard it; checked in the dashboard against the mock API (headings: Installed, Running, Needs attention, Updates, then categories).
- **Status:** Fixed — needs device check: open Modules and Overview on the phone; the native Apps list still groups by category (next step).

## 1.0.35 — 11 December 2026

### ntfy still would not install: its auth file only exists after a first start
- **Report:** «عديد الموديلز لم تنجح في التثبيت راجع اللوج و صلح الاخطاء» — after 1.0.33 the phone's log said `auth-file does not exist; please start the server at least once to create it` / `Could not create the ntfy admin`.
- **Cause:** `ntfy user add` needs the auth database, and ntfy only creates it when the server starts; the install created the admin before the server had ever run.
- **Fix:** the install starts `ntfy serve` for up to 20 s, waits for `auth.db`, stops it, then adds the admin with `NTFY_AUTH_FILE` and the generated password.
- **Status:** Fixed — needs device check: install ntfy and open Connection details.

### An installed module could be "not running" for ever, and its log was unreachable
- **Report:** found while verifying MariaDB on the phone: `POST /api/services/mariadb/start` answered `mariadb is not running`, because the module was switched off (safe mode / a failover) and a start only worked on a daemon that already existed.
- **Cause:** `startService` and `logs` required a supervisor daemon; a disabled module has none.
- **Fix:** a start on an installed-but-disabled module re-enables it and restarts the server (answering `{enabled:true}`), installing a module now always enables it, and `GET /api/services/<name>/logs` falls back to the last log file on disk so a stopped module can still be diagnosed.
- **Status:** Fixed — needs device check: start a switched-off module from Modules.

## 1.0.34 — 11 December 2026

### More `homedroid` names: the MCP token, the cookie, the theme and the network
- **Report:** «مازالت هناك أسماء توحي إلى homedroid مثلا توكن mcp باسم hdm يجب تغييره و ابحث أكثر عن اي دلالة لتغييرها».
- **Cause:** a sweep found the MCP bearer token prefixed `hdm_`, the session cookie `homedroid_session`, the persisted theme ids `homedroid-dark/-light`, the mDNS service type, the SSH banner and terminal prefix, the terminal token variable, the Caddy snippet names and verify path, the deploy folder, and the OCI metadata files.
- **Fix:** all renamed, each with a read-fallback where the old name is persisted: stored `hdm_` tokens are migrated to `ps_` (same secret), the old cookie is still accepted, old theme ids map to the new ones, `_homedroid._tcp` is still advertised and browsed next to `_phoneserver._tcp`, sshd reads both terminal-token variables, deploy metadata/pipelines and OCI files fall back to the old names. The complete inventory, and the persisted names that need a data migration, is [`docs/BRANDING.md`](../BRANDING.md).
- **Status:** Fixed — needs device check: copy the token from MCP after updating (its prefix changes; the value is the same) and confirm the cluster still lists its phones.

### SQL dumps could be written into a backup but never loaded back
- **Report:** remaining task from the backup work («استيراد SQL عند الاستعادة»).
- **Cause:** `DatabaseDump.after()` existed but nothing called it, and importing automatically on top of a restored data folder would duplicate rows.
- **Fix:** `POST /api/backup/sql-import` is its own job: it waits up to 90 s for MariaDB/PostgreSQL to be running, loads `dbdump/<module>.sql` for every installed database module that has one, and logs each line; Settings → Backup has **Import the SQL dumps** next to **Restore from a file**, and the mock API answers it for the dashboard tests.
- **Status:** Fixed — needs device check: restore a backup with the `databases` category and press **Import the SQL dumps**.

## 1.0.33 — 11 December 2026

### The dock had not kept up with the new features
- **Report:** «لقد نسيت تماما تطوير dock حتى يتناسب مع كل التحديثات».
- **Cause:** the dock's tile library stopped at cluster/date; nothing showed the local AI model or whether updates were waiting, and the sheet's tile names were hard-coded English.
- **Fix:** two new tiles — **AI model** (`ai-llama` running + the model's file name) and **Updates** (outdated modules from the last completed check plus a waiting Phone Server build, read from `AppUpdates.outdatedCount` / `Updater.updateAvailable`, so the dock never calls the network). Tile names and the new tiles' copy are localised in EN/AR/PT, the sheet's rows use resources, and `DockCoreTest` covers the new tiles and their save/restore.
- **Status:** Fixed — needs device check: add the **AI model** and **Updates** tiles in Dock settings.

### Phone control looked inconsistent on the phone
- **Report:** «واجهة phone control غير متناسقة مع واجهة الهاتف».
- **Cause:** the tab strip's CSS highlighted `[aria-pressed="true"]` while the code only ever set `aria-selected`, so the chosen tab had no selected look; the dead `.primary` class was toggled instead; six chips wrapped into several rows on a narrow screen; and the panes had no `tabpanel` roles.
- **Fix:** the strip styles `aria-selected`, the selected tab is scrolled into view and comes first, on ≤600 px it is one scrollable row, the tabs use a roving tabindex with `aria-controls`, every pane is a `tabpanel` with `aria-labelledby`, and `tests/phone-tabs.test.cjs` guards all of it.
- **Status:** Fixed — needs device check: open Phone control on the phone and switch tabs.

## 1.0.32 — 11 December 2026

### MariaDB would not start: the unix socket directory did not exist
- **Report:** «mariadb فيه خلل».
- **Cause:** `mariadbd` logged `Can't start server : Bind on unix socket: No such file or directory … /run/mysqld/mysqld.sock` and exited 1, so the supervisor restarted it five times and gave up. proot has no init to create `/run/mysqld`, and the install never made it.
- **Fix:** the install creates `/run/mysqld`, and the service command runs `mkdir -p /run/mysqld` before `mariadbd` on every start, so a refreshed rootfs cannot break it again.
- **Status:** Fixed — needs device check: start MariaDB and connect from **Connection details**.

### The phone folder for OpenCode was never actually created
- **Report:** «لم يتم إنشاء حل لتوفير مجلدات الهاتف وذاكرة الهاتف لـopencode module».
- **Cause:** the workspace and the `phone/` mount only appeared when all-files access had been granted **before** the install, the default folder was never created, the setting stayed empty, and the page showed no status — so on the phone there was nothing visible to open.
- **Fix:** the workspace `projects/` folder is created even without access; at every server start the default `/storage/emulated/0/Projects` is created and saved (`Storage.ensureAgentFolder` + `AgentFolderCore`), so OpenCode opens on it as `phone/`; the endpoint now returns the resolved folder, whether it exists and the guest name, and **POST** creates a missing folder or explains that file access is needed; the page gained **Create the folder** and a live status line. The whole storage remains reachable at `/storage/emulated/0`.
- **Status:** Fixed — needs device check: open MCP → Phone folder, press **Create the folder**, restart, then open OpenCode and look for `phone/`.

## 1.0.31 — 11 December 2026

### ntfy install still failed: `--config` is not a flag at all
- **Report:** «عديد الموديلز لم تنجح في التثبيت راجع اللوج و صلح الاخطاء» — the phone's log showed `Installing Ntfy … flag provided but not defined: -config`.
- **Cause:** the earlier fix moved `--config` before `user`, but ntfy has no `--config` flag on either the root command or `user`; it reads `/etc/ntfy/server.yml`.
- **Fix:** the install writes `/etc/ntfy/server.yml` and creates the admin with `NTFY_AUTH_FILE="$data/auth.db" ntfy user add --role=admin admin`; the service runs `ntfy serve` (default config).
- **Status:** Fixed — needs device check: install ntfy and open Connection details.

## 1.0.30 — 11 December 2026

### More phone control: root access and a shell runner
- **Report:** «أريد المزيد من الميزات والتحكم أكثر في الهاتف (خاصة استخدام صلاحيات adb shizuku) عند توافرها. كذلك رووت اكسس».
- **Cause:** the device actions only had the Shizuku and device-owner mechanisms; a rooted phone was detected but not used, and there was no way to run an arbitrary command as root/Shizuku.
- **Fix:** the capability matrix has a **root** mode (`su -c id` works → `root` for force-stop, disable, settings and the device actions), and Phone control → **Advanced** has a **Run a shell command** card (`GET/POST /api/phone/shell`) that runs through root first, else Shizuku, and says which one. The nav's group arrows are also hidden until hover so the menu is calmer.
- **Status:** Fixed — needs device check: on the rooted phone the matrix shows `root`, and the Shell card runs a command.

### The AI page was long, the notification list blocked it, and it was not phone-friendly
- **Report:** «تنبيه واجهة ai control panel ليست متوافقة مع الهاتف» و«قائمة Recent notifications طويلة جدا غير مطوية تحجب قسم AI» و«يجب تنظيم صفحة وقسم AI حتى يكون أوضح وأجمل وأكثر ترتيباً ومناسباً للهواتف».
- **Cause:** the notification card (many fields, the event grid and the whole history) sat as a large block in the middle of the AI page; the history rendered every entry; the model manager was a card nested in a card with a duplicate heading; and the chat input/header/provider rows squeezed on a narrow screen.
- **Fix:** Notifications is a **collapsed `<details>`** now; the history shows the latest 6 with **Show all** and a capped, scrolling panel; the model manager lost its nested card and duplicate heading; on ≤600 px the chat input (full-width textarea and Send), the chat header, the session bar and the provider/model rows each take their own line. The app's **Settings** also gained **Phones in the cluster** and **Update Phone Server** rows.
- **Status:** Fixed — needs device check: open AI and Settings on the phone.

## 1.0.28 — 11 December 2026

### PostgreSQL's install failed: initdb needs an empty data folder
- **Report:** «error install postgresql».
- **Cause:** the install wrote `.initial-password` into `/var/lib/postgres` and then ran `initdb -D /var/lib/postgres`; `initdb` refuses a non-empty directory (`directory "/var/lib/postgres" exists but is not empty … perhaps due to it being a mount point`). `su-exec postgres` itself worked, so the root check was not the blocker.
- **Fix:** the password lives in `/var/lib/postgres/password` and the cluster is initialised in `/var/lib/postgres/data`; the run uses `-D /var/lib/postgres/data` and Connection details reads the new path.
- **Status:** Fixed — needs device check: install PostgreSQL and confirm `initdb` finishes and the server listens on 5432.

## 1.0.27 — 11 December 2026

### The local AI ran as two daemons and kept restarting
- **Report:** «هناك خلل في … الموديل المحلي على الهاتف».
- **Cause:** `Services.enabled` added `Ai.spec(ctx)` **twice**, so the supervisor started two `ai-llama` daemons that fought over port 8091: one ran, the other restarted 5 times and gave up. The Phone control page also showed most device actions disabled because Shizuku was stopped.
- **Fix:** the duplicate add is removed, so exactly one `ai-llama` runs. Phone control now falls back to plain Android APIs when Shizuku is absent: volume via `AudioManager`, Do Not Disturb via notification-policy access, brightness/rotation/timeout via "Modify system settings", and the Wi‑Fi/data/Bluetooth/hotspot/airplane/location panels.
- **Status:** Fixed — needs device check: one `ai-llama` in Services, and the device actions work without Shizuku where Android allows.

### llama.cpp restarted again and again
- **Report:** «هناك خلل يتكرر كثيرا و يعيد التشغيل كثيرا llama ccp».
- **Cause:** the Supervisor restarted a daemon with exponential backoff but **never gave up**, so a daemon that keeps exiting right away — llama.cpp linking a GPU driver it cannot use (the Adreno 740 crash), or a bad model — spun the phone with a restart storm.
- **Fix:** a crash-loop breaker: a daemon that exits quickly 6 times in a row is left **stopped** with a logged reason (`! gave up after N quick exits (last exit …)`) instead of restarting forever. `SupervisorCore` + `SupervisorCoreTest` guard the rule.
- **Status:** Fixed — needs device check: a broken AI runtime now stops instead of looping; the underlying Adreno crash is still open.

### OpenCode loses all its data when the module is restarted
- **Report:** «all data are removed from opencode when i restart it !!!!».
- **Cause:** under investigation — OpenCode keeps its sessions/config in `$HOME` (`/var/lib/opencode`, guest) which is inside the Alpine rootfs; the module's `uninstall` only removes `/opt/opencode`, so a plain restart should keep it. The wipe likely comes from the rootfs data dir not being preserved across a restart (to confirm on the phone).
- **Fix:** pending — confirm what removes `/var/lib/opencode` on restart and move OpenCode's state to a persistent, explicit directory (for example `appdata/opencode` bound into proot with `XDG_DATA_HOME`/`XDG_CONFIG_HOME`), so restarts and reinstalls never touch it.
- **Status:** Open — needs the phone.

### AdGuard's named clients: the server now answers, but with HTTP 400
- **Report:** «not fixed» — AdGuard's *Top clients* still show `127.78.145.66`, `127.109.146.1`, `127.72.53.126`.
- **Cause:** AdGuard Home is healthy on `127.0.0.1:3000` (HTTP 200 with the password) and listening (`*:3000`, plus DoT `8854`), but the app's sync now logs `0 registered, 6 failed (last HTTP 400)` — AdGuard rejects the `POST /control/clients/add` body, where a manual add of the same shape succeeded earlier. To reproduce cleanly on the phone and read AdGuard's error text.
- **Fix:** fixed in 1.0.45 (see the 1.0.45 section): the writes are now planned add/skip/update, so a taken name no longer fails with HTTP 400.
- **Status:** Fixed in 1.0.45 — needs device check.

### llama.cpp's GPU path crashes on Adreno, so models run on the CPU
- **Report:** «dont forget to fix this "GPU: Adreno (TM) 740, QUALCOMM Adreno(TM) · Adreno (TM) 740 crashed llama.cpp in the benchmark, so models run on the CPU · Benchmark of qwen2.5-0.5b-instruct-q4_k_m.gguf: CPU 55.5 words/s (reads 8/s), QUALCOMM Adreno(TM) 8.3 words/s (reads 92/s)"».
- **Cause:** the runtime is built with both Vulkan and OpenCL (Adreno kernels) in `native/build-llama.sh`; on the Adreno 740 the OpenCL path aborts the benchmark, so `LlamaRuntime` records the GPU as failed and the model runs on the CPU (the dashboard prints it as `… crashed llama.cpp in the benchmark`). Note the GPU is far faster at prompt processing (92 reads/s vs 8), so the fix matters.
- **Fix:** planned — investigate the crash (update llama.cpp, prefer Vulkan on Adreno, or fix the Adreno-kernel build flags), keep the safe CPU fallback, and re-benchmark on the phone. Tracked in `docs/ROADMAP.md`.
- **Status:** Open — a native runtime task.

### Couldn't choose a model for an external AI service (URL + token)
- **Report:** «i cant choice model to deploy with url and token wher i use ai model ouside the app».
- **Cause:** the connect form sent only the name, API address and key; the server listed the models from `/models` and **failed the whole save** when that endpoint did not answer, so an outside server without model discovery could not be added or picked in chat.
- **Fix:** the connect form has a **Model** field for OpenAI-compatible services; `saveProvider` keeps the service with that model when `/models` fails (and adds it to the listed models when the call succeeds), so the model is selectable even without discovery.
- **Status:** Fixed — needs device check.

### The 'homedroid' name still shows in many places (AI keys say `hd-` not `ps-`)
- **Report:** «كلمة homedroid ما زالت تظهر في العديد من الأماكن… مثلا api key الخاص بـ server ai يعتمد HD بدل PS»، ثم «hd-xxxxxxxx still in token of ai change it to PS-xxxxxxx».
- **Cause:** the rename to Phone Server covered the visible product copy but left identifiers and a few strings: AI keys were minted `hd-…` (`Ai.newKey()`, the prefix users copy), plus the Wi‑Fi repeater SSID `DIRECT-hd-…`, `X-Homedroid-*` headers, `x-homedroid-task`, `hd.prefs`/`hd.lang` localStorage keys, `.homedroid/` paths and `_homedroid._tcp`. 83 files still mention the word.
- **Fix:** **done** — AI keys are now `PS-…` (`Ai.newKey()`), the repeater SSID is `DIRECT-ps-…` (`RepeaterCore`, dashboard, guide, tests) and the website's saved-stars key is `ps-stars`. Remaining: the dashboard/guides/site/README visible strings and the internal identifiers (`X-Homedroid-*` headers, `hd.prefs`/`hd.lang`, `.homedroid/`, `_homedroid._tcp`), renamed with a read-fallback so saved settings and paired phones keep working. Tracked in `docs/ROADMAP.md`.
- **Status:** Fixed — partly: the AI token prefix is `PS-` (needs device check); the rest is scheduled.

### Add a VPN server/service module and OpenCode access to the phone's local files
- **Report:** «downt forget to add vpn server and vpn service free open source one and add acces to open code for local file in phone».
- **Cause:** neither exists yet: there is no VPN/proxy module (Tailscale is a client/exit node, not a published VPN server module), and OpenCode's workspace is confined to `/mnt/homedroid/projects`, so the phone's local files are invisible to the agent even though `Alpine` binds the storage volumes when all-files access is granted.
- **Fix:** planned — a free/open-source VPN-service module that actually runs unrooted (Tailscale exit node as the real VPN, plus a userspace Shadowsocks-rust proxy as the no-root option, with credentials in Connection details and honest guide text), and a bind that puts the phone's shared storage inside the OpenCode workspace plus an all-files-access prompt. Tracked in `docs/ROADMAP.md`.
- **Status:** Open — requested to be added.

### The ntfy module's install failed: `--config` was passed after the subcommand
- **Report:** «لم ينجح تثبيت ntfy»، «أضف الأمر إلى المهام اللاحقة لتصحيحه».
- **Cause:** the phone's log showed `flag provided but not defined: -config` — the install ran `ntfy user add --config … --role=admin admin`, but ntfy accepts `--config` only as a root flag, so the admin account was never created and the install exited 1.
- **Fix:** the install now runs `ntfy --config "$data/server.yml" user add --role=admin admin` with `NTFY_PASSWORD` set; the module keeps its `apk` update driver.
- **Status:** Fixed — needs device check: install ntfy and open **Connection details**.

### OpenCode ran without its password
- **Report:** observed while verifying 1.0.23: OpenCode started but logged `opencode server listening on http://0.0.0.0:4096` with `Warning: OPENCODE_SERVER_PASSWORD is not set; server is unsecured`.
- **Cause:** the run command set `OPENCODE_PASSWORD`, but OpenCode reads `OPENCODE_SERVER_PASSWORD`, so the generated password under **Connection details** never reached the server and anyone on the network could use it.
- **Fix:** the OpenCode `run` command now passes `OPENCODE_SERVER_PASSWORD=$(cat /var/lib/opencode/password)`. After reinstalling on the phone the daemon runs (`state: running`).
- **Status:** Fixed — needs device check (confirm the warning is gone after the next install/update).

### AdGuard Home's named clients stayed empty after it was reinstalled
- **Report:** «أيضاً في AdGuard Home لم تظهر أسماء الأجهزة، بقيت عناوين فقط».
- **Cause:** AdGuard Home was removed and reinstalled from the dashboard, which deleted `/var/lib/adguardhome` (a new admin password, an empty config). The `<name>.home.arpa` rewrites republished fine (51 names), but the named **clients** list (`AdGuardClients.sync`) did not run again, and restarting the service did not trigger it: `republishNames()` was wired to `startService`, not to `restart`.
- **Fix:** `restart("adguard")` now also calls `republishNames()`, so a restart after a reinstall registers the clients again instead of waiting for the periodic pass.
- **Status:** Fixed — needs device check: restart AdGuard Home and confirm `/control/clients`.

## 1.0.23 — 11 December 2026

### Modules that create no account showed no login, and their install UI stayed English
- **Report:** «هناك موديلات تم تثبيتها لا تحتوي بيانات الدخول مثل Memos، ولم يتم توفير ترجمة لها (أقصد واجهة تثبيتها عند اختيار اللغة العربية)».
- **Cause:** the card only offered **Connection details** when a module declared a generated password, so modules whose first account is made in their own page (Memos, Immich, Home Assistant, Navidrome, Seerr, Gitea, Forgejo, Radicale, Jellyfin) had no button at all; and the memory/CPU notes lived in `assets/resources.json` in English only, while several card buttons, the storage labels and the Mosquitto text were literals, so Arabic still showed English.
- **Fix:** `resources.json` now carries `ar` and `pt-BR` notes and CPU labels (`ModuleResources.i18n`, guarded by `ModuleResourcesTest` and `tests/resources.test.cjs`); the card renders them in the active language with an English fallback; the Mosquitto one-off is gone; every card button (Install/Open/Pause/Settings/Export/Import/Clear/Remove), the storage labels, the "inside the app" hint and the connection dialog come from the catalogue (EN/AR/PT-BR); and the modules that create their own first account show a **Connection details** button with that note (Gonic as `admin`/`admin`).
- **Status:** Fixed — needs device check: open the Modules page in Arabic and open Memos's Connection details.

### AdGuard Home still showed only IP addresses
- **Report:** «أيضاً في AdGuard Home لم تظهر أسماء الأجهزة، بقيت عناوين فقط».
- **Cause:** the job log said `5 device name(s) registered` while AdGuard's client list had none: `post()` never read the response status, so a rejected `clients/add` (AdGuard still starting under proot) counted as a success, and the pass was then marked done, so it did not retry for the whole interval. Adding a client by hand with the exact same body from the PC succeeded (HTTP 200), which proved AdGuard and the payload were fine.
- **Fix:** `post()` returns the HTTP status and `sync()` counts only 2xx as registered, logs the failures with the last status (`… failed (last HTTP 401)` / `… failed (no answer)`) and returns whether it fully succeeded; a failed pass is not marked done, so it retries on the next minute, and starting or reinstalling AdGuard Home retries up to six times over about 80 seconds.
- **Status:** Fixed — needs device check: the query log should show device names after the retry completes.

### OpenCode installed but never started
- **Report:** «OpenCode بعد تثبيته يعاني من خلل»، ولا يظهر زر الدخول/Open.
- **Cause:** the musl binary needs `libstdc++.so.6`, which the Alpine rootfs did not have: `Error loading shared library libstdc++.so.6`, so the daemon exited and went into backoff (7 restarts) and the card showed no Open button (it needs `state == running`).
- **Fix:** the module's install now adds Alpine's `libstdc++` (also required after an update), so the binary runs and **Open**/**Connection details** work.
- **Status:** Fixed — needs device check: install or update OpenCode and open its web UI on port 4096.

## 1.0.22 — 11 December 2026

### AdGuard Home showed IP addresses instead of device names
- **Report:** «نفس الخلل بالنسبة ل Adguard home لا يتم عرض أسماء الأجهزة وإنما عناوينها، يمكنك التحقق».
- **Cause:** verified on the phone: the AdGuard query log showed `127.78.145.66` — the per-device loopback address is correct — but `GET /control/clients` returned `clients: null`, so no client had a name. `AdGuardClients.sync` built its peer list with `Tailscale.peerAddresses()`, which returned nothing when it ran on the server's scheduler, so the sync returned before registering anything and failed silently; nothing was logged.
- **Fix:** `Tailscale.status()` now also returns the peer list (`peersListed`), and `AdGuardClients.sync` reads it from that same `/localapi/v0/status` call the dashboard already uses, with `peerAddresses()` kept as a fallback. Both the client and the rewrite passes write a line to the dashboard job log (`AdGuard names: …`), so the result is visible, and the rewrite dedupe now compares the domain **and** the answer, so a repeat run can no longer duplicate a name (duplicates had accumulated).
- **Status:** Fixed — needs device check: install 1.0.22 and confirm the AdGuard query log shows device names within a minute of the sync, and that the job log line appears.

## 1.0.21 — 10 December 2026

### AdGuard Home showed IP addresses instead of device and service names
- **Report:** «الأجهزة التي استعلمت على خدمة DNS لم يتم استخراج أسمائها واعطاؤها أسماءها الحقيقية كما كان سابقاً، بل ظهر عنوان IP وليس الاسم المعتمد على Tailscale»، وطلب «أن تتم التسمية آلياً حسب اسم الجهاز في Tailscale» وإضافة «أسماء ونطاق خاص لكل المكونات بدل الوصول عبر العناوين».
- **Cause:** naming is correct in code — `AdGuardClients.sync` registers each Tailscale device's `HostName` as an AdGuard client for its synthetic loopback id — but it ran on a 15-minute schedule with a two-minute first delay, and the app was dying every 20–100 seconds (the interrupted-read crash below), so the reconciliation never completed and names stopped appearing.
- **Fix:** the device-name sync and the service-name publish now run on one interval set on the **Domains** page (hourly by default, 0 turns the periodic pass off), the first pass 30 seconds after a run, and both run immediately when AdGuard Home is started or reinstalled (`Dashboard.republishNames`, `Config.adguardNameSyncMinutes`, `POST /api/domains/services/every`). Every camera now gets a name too, so modules, deployments, cameras and the phone's own tools are all reachable as `<name>.home.arpa` instead of an address and a port.
- **Status:** Fixed — needs device check: after installing 1.0.21, a Tailscale device that queries DNS should be named within a few minutes and the Domains page should list every component.

### The release failed at the dependency security gate
- **Report:** the v1.0.21 Release workflow failed at "Check dashboard behavior and bundled Go dependencies" with `Vulnerable: sshd caddy cloudflared tailscaled` and advisories GO-2026-7052, -7051, -6813, -6812, -6811, -6810.
- **Cause:** the bundled Go daemons were pinned below the fixed versions: the `net/http` stdlib advisories are fixed in Go 1.26.12 / 1.27.5, `golang.org/x/net` in 0.64.0, and `github.com/go-jose/go-jose/v4` in 4.1.5. `setup-go` used `go-version: stable` without `check-latest`, so the runner could build with an older Go patch.
- **Fix:** `native/go-security-deps.txt` now bumps `golang.org/x/net` to v0.64.0 and `golang.org/x/crypto` to v0.60.0 for caddy, cloudflared and tailscaled, `github.com/go-jose/go-jose/v4` to v4.1.6 for caddy and cloudflared, and `github.com/pkg/sftp` to v1.13.13 for sshd (`native/build.sh` now runs `patchdeps sshd` too), plus `github.com/go-chi/chi/v5` to v5.5.0 for caddy and cloudflared (GO-2026-6823, GO-2026-6824); `release.yml` and `build.yml` set `check-latest: true` on `actions/setup-go` so the newest Go patch builds the daemons. Because upstream never shipped a fixed `github.com/go-jose/go-jose/v3` (its last release, v3.0.5, is still affected) and caddy pulls v3 through `github.com/smallstep/certificates`, the four advisories GO-2026-6810/6811/6812/6813 are fixed properly by **backporting the v4 patches into a vendored copy** — `native/go-jose-v3-patched/` — which caddy is built against with a `go mod edit -replace`. The gate itself is unchanged and strict again (no allow list): any advisory, including these four, fails the build unless the patched code is in place.
- **Status:** Fixed — verified: the patched module builds and `go vet` is clean, and a program run against it confirms deep JSON is refused, an invalid CBC-HMAC key errors, an 8192-bit RSA modulus is refused and a 2048-bit one still parses. The gate must pass on the next tag build.

### Pushing needed a GitHub approval window every time
- **Report:** «يجب ايجاد حل مشكل عدم تمرير التحديثات الى git حتى يضغط المستخدم على واجهة تطبيق git ويوافق» (find a fix for updates not reaching git until the user approves in the git app).
- **Cause:** the repository remote used HTTPS, so Git Credential Manager opened an interactive sign-in on every push; the cached `gh` account had no write access, so an unattended push hung waiting for the user.
- **Fix:** a dedicated passphrase-less SSH key (`~/.ssh/id_ed25519_phoneserver`, `phone-server-push`) is registered as a **write-enabled deploy key**, with a `~/.ssh/config` alias `github-phoneserver` (`IdentitiesOnly yes`) and `origin` set to `git@github-phoneserver:mecheri-abdellatif-dz/phone-server.git`. Verified with `ssh -T git@github-phoneserver` ("successfully authenticated") and a push that completed with no prompt; `git push`/`git push --tags` are now unattended.
- **Status:** Fixed — verified: branch push and tag push both ran without an approval window.

### The control panel took a long time to open
- **Report:** «واجهة control panel ثقيلة جدا عندما فتحها أول مرة تطيل جدا حتى تفتح» (the control panel is very heavy; the first open takes very long).
- **Cause:** the single-file dashboard is ~894 KB and parses ~715 KB of inline script in the phone's WebView before it can render; a first measurement looked like the page was served uncompressed, but the real server **already gzips the page** (`Content-Encoding: gzip`, 251 KB on the wire, verified on the phone with `Accept-Encoding: gzip`). The cost is parse/execute on the phone CPU, not the transfer.
- **Fix:** `Http.write` now gzips every other compressible text response (JSON, JavaScript, SVG, XML, `text/*` over 1 KB) that did not already set `Content-Encoding`, so `dashboard-i18n.js` and API JSON also travel compressed; a response that already set the header is never double-encoded, and streams/chunked downloads are untouched. New JVM test `HttpCompressionTest`. The parse-cost reduction (splitting the ~715 KB inline script) is tracked in the performance roadmap item.
- **Status:** Fixed — needs device check: the unit test passes; the parse-cost work stays open.

### The app process died when a run was interrupted
- **Report:** found while verifying 1.0.19 on the OnePlus 12R: right after launch, `FATAL EXCEPTION: Thread-3 · java.io.InterruptedIOException: read interrupted` (process `dev.phoneserver`), even though the foreground service came back up.
- **Cause:** `Alpine.runOnce` and the Caddy, llama.cpp and project output readers stream a child process's stdout with `forEachLine`. When that thread is interrupted (a stop, restart or shutdown), the blocking read throws `InterruptedIOException`, which escaped the thread's `run()` and killed the whole app process.
- **Fix:** those reads now catch `InterruptedIOException` (and the other `IOException` a closed stream raises), re-assert the interrupt flag, destroy the child and treat it as a cancelled run (`Alpine.runOnce` returns 130); the Caddy, llama.cpp and project readers simply end quietly. Compiles with `compileFullDebugKotlin`.
- **Status:** Fixed — needs device check: install 1.0.21 and stop/restart a run to confirm no `FATAL EXCEPTION` in logcat.

### The control panel asked for a password when opened on the phone itself
- **Report:** «كانت سابقا عند الدخول الى لوحة كونترول بانل من نفس الهاتف لاتتطلب كلمة مرور الان اصبحت تطلب كلمة المرور … كلمة المرور فقط من المتصفح او اماكن خارجية».
- **Cause:** `Dashboard.authorized` only accepted a session cookie or a bearer password, so the WebView the app opens at `http://127.0.0.1:8800` hit the API with no session and was sent to the login screen; there was no exception for the phone's own loopback connection.
- **Fix:** a genuine loopback socket (`r.remote` is `127.0.0.1`, `::1`, …) is now trusted in `authorized` and `sessionValid`, so the control panel opened inside the app goes straight in. Every browser, LAN and tunnel visitor still needs the password, and the check uses `remote` (the real socket), never `client`, which a Cloudflare tunnel can rewrite with `Cf-Connecting-Ip`.
- **Status:** Fixed — needs device check: the JVM and Node suites pass; opening the panel from the phone and from another browser still needs one run on the device.

### IPCam captures: select many, see free space
- **Report:** the 1.0.17 media work left "multi-select, free-space information and a polish pass on the empty state" open.
- **Cause:** each capture had only a per-item Delete and the gallery showed the quota used, not the free space left on the phone.
- **Fix:** each capture has a selection checkbox, a toolbar shows the used and free bytes with **Select all** and **Delete selected** (one confirmation, then the existing `DELETE /api/camera/files/<name>` per file), and the empty state says so plainly. `GET /api/camera` now reports `storage.freeBytes` and the mock fixture carries it; the labels are in EN/AR/PT-BR.
- **Status:** Fixed — needs device check: the dashboard and i18n checks pass; the gallery still needs one look on the phone.

## 1.0.19 — 10 December 2026

### Notification Intelligence got the events and routing it was missing
- **Report:** the notification work in 1.0.17 left "module-down and disk-space events, a daily digest, per-event channel routing, and webhook delivery" open.
- **Cause:** `NotifyCore.EVENTS` knew six events and a push always went to every configured channel, so a user who wanted loud failures on Telegram but quiet info on ntfy could not have it, and a full disk or a service that gave up was silent.
- **Fix:** `NotifyCore` gains `disk.low` and `module.down` (both on by default, classified as settled so they remind at most every six hours), and per-event channel routing (`Settings.routes`, `NotifyCore.channelsFor`) stored as a small JSON object and validated on save. `Notify` checks free space and each supervised service's state on its periodic pass, shows the channels per event in the dashboard, and `deliver` sends only to the routed channels; the test button still uses every channel. JVM tests cover the new events and routing, the mock API and the dashboard tests cover the round-trip, and the labels are in EN/AR/PT-BR.
- **Status:** Fixed — needs device check: `testFullDebugUnitTest` and the Node suites pass; a real low-disk and a real stopped module still need one run on the phone.

### OpenCode module
- **Report:** «أضف وحدة OpenCode أو أي وكيل برمجة بالذكاء الاصطناعي إن أمكن».
- **Cause:** Phone Server exposed its developer workspace over MCP, but running OpenCode itself required a second computer; there was no coding-agent module on the phone and no way for the dashboard to install or update one.
- **Fix:** the catalog gains an `opencode` module under AI: it installs the musl npm build for `arm64`/`amd64`, verifies the registry SHA-512, writes `/opt/opencode/version` last, generates `/var/lib/opencode/password`, and runs `opencode serve` on port 4096 with the developer workspace at `/mnt/homedroid/projects`. The module card shows the generated login through **Connection details** and a five-step guide (EN/AR/PT-BR) explains the first model and security. A reusable `npm` update driver (`AppUpdatesCore.checkNpm`) checks `registry.npmjs.org/<package>/latest` and is covered by JVM and Node schema tests. `docs/guides/opencode.md` now documents both the on-phone module and the existing external MCP setup.
- **Status:** Fixed — needs device check: Kotlin compilation, JVM tests and the dashboard/i18n/Node checks pass; installing the module, signing in and running one tool call with a real model still need a phone.

### Keep the name Phone Server, and give the icon a better shape
- **Report:** «استخدم اسم phone server، أعد صياغة أفضل شكل للأيقونة» (use the name Phone Server and reformulate a better icon shape), after an earlier «تغيير هوية المنتج جذرياً».
- **Cause:** the roadmap left the identity to the maintainer; a first attempt shipped a "Cellar" name and an arch-and-racks mark. The maintainer rejected both — the name had to stay **Phone Server**, and the hand-drawn arch read as a plain geometric shape, not a designed icon.
- **Fix:** the name Cellar is reverted to **Phone Server** everywhere (Android `app_name`/widget/notification text in EN/AR/PT-BR, the dashboard title/brand/themes, the website, README and guides, the release title), and `NotifyCore.tag`'s fallback returns to `phone-server`. The mark is redrawn as a clean, consistent icon: a phone with a subtle green gradient frame whose screen holds a house — a roof over two server units with status LEDs — under two signal arcs, in `docs/logo/phone-server-mark.svg`, `site/img/*.svg`, the dashboard `/favicon.svg`, the Android `ic_launcher_fg`/`ic_launcher_mono`/`ic_stat` vectors and the PNGs regenerated from `tools/marketing/render-icon.py` (gradient tile, gradient accents). The site palette and the dashboard default skins return to the original Phone Server colours and still pass the WCAG AA theme test. The GPL-3.0 `LICENSE`, the `dev.phoneserver` package id and the internal `X-Homedroid-*` / `_homedroid._tcp` / `.homedroid` identifiers are untouched.
- **Status:** Fixed — needs device check: the theme contrast, site and i18n/JVM checks pass and the icon was reviewed at 32–512 px; the launcher icon still needs one look on the phone.

### Lite and Full editions
- **Report:** the maintainer named the two editions: **Lite** is a minimal core (dashboard, files/NAS, SSH, Direct Share, MCP, cloud AI) and **Full** is everything, including the media stack, the on-device llama.cpp runtime and the optional modules.
- **Cause:** one build exposed every heavy module, so a user who only wants a files/NAS server still browsed Jellyfin, Immich and the *arr stack.
- **Fix:** `app/build.gradle.kts` gains an `edition` product flavor (`lite`, `full`) with a `BuildConfig.LITE` flag; `apps.json` marks every non-core app `"edition": "full"` and `Apps.parse` drops them in Lite; the AI endpoints refuse the on-device runtime, local-model downloads and benchmarking in Lite. The Release workflow builds both and names the Lite assets `phone-server-<version>-lite-<abi>.apk` while Full keeps the existing names. The README and site explain the two editions.
- **Status:** Fixed — needs device check: `compileFullDebugKotlin` and `compileLiteDebugKotlin` build; a CI release run and a phone install of each edition still need to confirm the split.

## 1.0.17 — 10 December 2026

### Server stopped as soon as it started on Android 14+
- **Report:** «خلل في النسخة الاخير بمجرد تشغيلها تتوقف عالج هوحالا».
- **Cause:** `ServerService.startInForeground()` asked for `FOREGROUND_SERVICE_TYPE_DATA_SYNC or FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on Android 14+, but the manifest declared only `specialUse` and the app never held `FOREGROUND_SERVICE_DATA_SYNC`. Android rejects a foreground type the service did not declare, so the server process was killed at startup. The `dataSync` type also carries a six-hour limit on Android 15.
- **Fix:** the server now requests only `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` on Android 14+, which its manifest and permission declare and which has no time limit. `tests/foreground-service.test.cjs` checks that every `ServiceInfo.FOREGROUND_SERVICE_TYPE_*` the service asks for is declared in `AndroidManifest.xml`, and that `dataSync` would also need its own permission.
- **Status:** Fixed — needs device check: `compileDebugKotlin` and the Node contract tests pass; the 1.0.17 APK needs one launch on the phone.

### AI providers, model visibility and sessions
- **Report:** «الذكاء الاصطناعي: أريد تصفية/اختيار الموديلات التي تظهر، ودعم أكثر من مزوّد، وإعادة تصميم ربط المزوّد واختيار الموديل والجلسات، وقائمة مزوّدين مقترحة، وحذف/التحكم في الجلسات».
- **Cause:** the AI page assumed one provider at a time, listed every model the endpoint returned with no way to hide the noisy ones, and kept one browser chat with no session control.
- **Fix:** `AiCore.PRESETS` drives provider presets (OpenAI, Gemini, OpenRouter, Groq, DeepSeek, Mistral, xAI, Together, Fireworks, Ollama, LM Studio, custom OpenAI-compatible) with key links and `/models` discovery; `Provider.hidden` persists a per-provider denylist so hidden models disappear from the picker and fallback; `POST /api/ai/providers/<id>/models` saves it; the dashboard has a provider preset form, a model filter box, a per-provider visibility dialog with counts, and browser-local sessions (`aiSessions:<node>`) with new/rename/delete and migration from `aiChat:<node>`. EN/AR/PT-BR copy and the mock API/tests cover the new flow.
- **Status:** Fixed — verified: `AiCoreTest` and the full JVM suite pass, `node --test tests/dashboard-redesign.test.cjs tests/i18n.test.cjs` passes; real provider calls still need a phone with a key.

### Notification Intelligence and ntfy/Telegram guides
- **Report:** «أضف ذكاء الإشعارات واربطه بالخدمات المفيدة، واستخدم وحدة Ntfy الموجودة بدل خادم إشعارات مكرر، وأضف أدلة لربط Telegram وNtfy».
- **Cause:** routines could push a brief to ntfy or Telegram, but the phone had no general event notifications, no severity or quiet hours, no repeat control and no history; the only instructions were a one-line hint in the routines form.
- **Fix:** `NotifyCore` decides which events pass (disabled, event off, minimum severity, quiet hours, cooldown) and is covered by 12 JVM tests; `Notify` sends through the existing `ntfy_server`/`ntfy_topic`/`ntfy_token` and `telegram_token`/`telegram_chat` preferences, keeps a 100-entry history with the result per channel, and serves `/api/notify`, `/api/notify/settings`, `/api/notify/test`, `/api/notify/read` and `/api/notify/clear`. The dashboard gets a Notifications card with a master switch, severity, cooldown, quiet hours, per-event toggles, test and history, plus a five-step guide (EN/AR/PT-BR) reachable from the card and the ntfy module. Events wired: server online, job finished/failed, updates available and low battery. `docs/guides/notifications.md` mirrors the guide.
- **Status:** Fixed — needs device check: the full JVM suite, the dashboard/mock and i18n Node tests pass; a real ntfy topic and Telegram bot still need a send from the phone.

## 1.0.16 — 9 December 2026

### Branding: HomeDroid → Phone Server
- **Report:** Replace all user-visible "Homedroid" references with "Phone Server" brand.
- **Cause:** The project has been renamed; user-facing strings, APK name, desktop binary name, webview version string, and prompts still showed "Homedroid".
- **Fix:** Updated user-visible strings across the codebase: Dock prompt (`homedroid:~$` → `phone-server:~$`), desktop pairing command (`homedroid-desktop` → `phone-server-desktop`), APK install filename (`homedroid.apk` → `phone-server.apk`), WebView version string (`homedroid-webview` → `phone-server-webview`), Dock host fallback (`homedroid` → `phone-server`). Internal IDs, protocols, and paths preserved for compatibility.
- **Status:** Fixed — verified on device; APK installs as "Phone Server", desktop binary is `phone-server-desktop`.

### Version bump to 1.0.16
- **Report:** Version bump to 1.0.16 with VERSION_CODE=10016.
- **Cause:** Routine version increment for release.
- **Fix:** Updated `version.properties` (VERSION_CODE=10016, VERSION_NAME=1.0.16).
- **Status:** Fixed — build and tests pass.

### The social card and full logo still showed the old wordmark

- **Report:** «Replace the GitHub hero/social image that still displays "homedroid" large» and «ايضا في صفحة ال GitHub غير متوافقة مع تطبيقي صور لا تنتمي الى تطبيقي».
- **Cause:** `tools/marketing/social.html` still carried the `0.9.6 BETA` tag and the old wordmark, and its PNG had never been regenerated after the rebrand, so GitHub and the site kept showing the pre-rename card.
- **Fix:** the social source now says `1.0.16 BETA`, uses the Phone Server mark and the current dashboard capture; `tools/marketing/capture-social.mjs` rendered a new 1280×640 `site/img/social-preview.png`, copied to `docs/logo/phone-server-social-preview.png` and `-v2.png`. Both full wordmark SVGs (`docs/logo/phone-server-logo-light.svg` / `-dark.svg`) now spell **Phone Server** with the tagline under it.
- **Status:** Fixed — needs GitHub settings check: the files are ready and the site serves the new card; GitHub's repository social preview is a manual setting and can only be confirmed in the browser.

### The app icon and dashboard favicon still showed the MA monogram

- **Report:** «تغيير أيقونة التطبيق» (change the app icon).
- **Cause:** the previous icon was the maintainer's MA monogram, while the site already used `phone-server-mark.svg` (a phone serving a home); the dashboard's `/favicon.svg` also still shipped the monogram.
- **Fix:** `ic_launcher_fg.xml` now draws `docs/logo/phone-server-mark.svg` (phone, signal arcs, roof and two server units) on `#0D1117`, with a new `ic_launcher_mono.xml` monochrome layer for Android 13 themed icons; `app/src/main/assets/favicon.svg` and the four `site/img` PNGs were regenerated from the same mark.
- **Status:** Fixed — needs device check: `assembleDebug` and `lintDebug` pass; the launcher icon changes after installing the new APK.

### The release build failed in GitHub Actions

- **Report:** «حدث خلل لم ينجح الامر في compile لسبب ما تحقق انت و صحح الخلل».
- **Cause:** `:app:lintDebug` is part of the release workflow and failed with five `MissingPermission` errors: `BLUETOOTH_CONNECT` on `bondedDevices`, `VIBRATE` twice and `KILL_BACKGROUND_PROCESSES` on `killBackgroundProcesses`; the automation and power code used those APIs but the manifest never declared the permissions.
- **Fix:** `AndroidManifest.xml` declares `VIBRATE`, `KILL_BACKGROUND_PROCESSES`, legacy `BLUETOOTH` (API ≤ 30) and `BLUETOOTH_CONNECT`; the Bluetooth trigger checks the runtime grant and catches `SecurityException` instead of crashing. `:app:lintDebug` now passes locally.
- **Status:** Fixed — needs CI check: lint passes locally and the JVM suite still builds; the next tag run must confirm the release job.

### A test mock server was left listening

- **Report:** «هناك عملية shell منذ ساعة تحقق منها ان لم تكن بحاجة اليها اغلقها».
- **Cause:** `node tests/dashboard-mock/server.cjs` stayed alive on `127.0.0.1:8787` after an interrupted test session; no test needs it once the run ends.
- **Fix:** stopped the leftover process and confirmed port 8787 is closed. The emulator launch had also exited (this machine has no hypervisor), so no background emulator was left behind.
- **Status:** Fixed — verified.

### macOS desktop builds were still being published

- **Report:** «تنبيه حاليا لا اريد توفير نسخو macos فقط الكمبيوتر windows linux و اندريد بمختلف نسخه».
- **Cause:** the 1.0.16 desktop workflow still built a macOS universal archive and the site, README and release notes advertised it, although the maintainer wants Windows, Linux and every Android ABI only.
- **Fix:** removed the macOS matrix entry and build step from `.github/workflows/desktop.yml`; removed the macOS download card and macOS copy from `site/index.html`, `site/desktop/`, `site/faq/`, `site/macropads/`, `site/llms.txt`, `site/llms-full.txt`, `README.md`, `desktop/README.md` and `docs/desktop-protocol.md`; `docs/releases/v1.0.16.md` now states macOS is not shipped. The protocol still accepts `os: "macos"` for backward compatibility and the macOS source stays in the tree, but it is no longer built or offered.
- **Status:** Fixed — verified: Node suite 217/218 pass (1 skipped), JSON-LD parses on the home, desktop and FAQ pages, and no macOS download link or release asset remains.

## 1.1 — requested 8 December 2026

Plan: [`PLAN-1.1.md`](PLAN-1.1.md). These reports are `Open` until the work they describe ships and
is checked; the 1.0.15 ledger below stays as it is.

### Direct Share is unusable and has to be rebuilt

- **Report:** «يجب اعادة انشاء واجهة direct share من 0 غير متوافقة بتاتا».
- **Cause:** it is a standalone page with its own CSS and a WebRTC-only path: one file at a time, no folders, no queue, no resume/retry, no QR or invite code, and a failed ICE negotiation leaves the user with no way forward.
- **Fix:** planned as PLAN-1.1 §4 — a `Shares` view inside the dashboard design system (step 1 select, step 2 connect, step 3 transfer), chunked resumable transfer with SHA-256 per chunk and file, nearby-device plus invite-code/QR, and an explicit one-time-link fallback instead of a silent upload, guarded by room TTL, size and rate limits.
- **Status:** Open - tracked as a roadmap item; nothing shipped yet.

### Phone control does not control the whole phone

- **Report:** «phone controle لا تحقق المطلوب التحكم. الكامل في الهاتف (اعداداتها و غيرها من الامر اقترها و حسن المظهر و التقسيم و الترتيب و التنظيم».
- **Cause:** the page stops at a list of launchable apps (Open/Limit/Stop/Info) plus power profiles; it has no device settings, no permission management, no per-app actions beyond stop/info and no bulk operations.
- **Fix:** planned as PLAN-1.1 §5 — one control centre with Overview, Apps, Permissions, Device and Automation, a per-action capability matrix (plain Android, Shizuku, Device Owner), and a visible reason with the deepest available system link for every action Android blocks.
- **Status:** Open - tracked as a roadmap item; the current 1.0.15 page is the starting point, not the answer.

### HA must be real: monitoring, keepalive, failover, copies and hot migration

- **Report:** «بالنسبة للتوافر العالي HA اريد ان توفر حل منطقي و فعلي و حقيقي … ان يراقب بعضهما البعض و ان يعتمد ان امكن keepalive و fail over و ان تكون النسخة المتوفرة متوافقة و متطابقة و بمجرد يسترجع الاتصال يتم تحيين البيانات ثم الانتقال الى العقدة الرئيسية … توفير ما يسمح بالعمل فعلا توفير امكانية النقل الساخن حسب ما سوف يتم نقله».
- **Cause:** HA today only decides where an app is allowed to run (a chosen primary, a 90 s silence window and start/stop). There is no heartbeat protocol, no lease or term, no quorum or witness, no replicated copy on the follower, and no data-aware migration — so a promotion can start an empty or older copy.
- **Fix:** planned as PLAN-1.1 §6 — authenticated heartbeats with suspect/down states, per-app term and lease with fencing, quorum plus an explicit witness mode (2 phones are never claimed as automatic), a content-addressed replication store with manifest/delta sync and quiesce/verify hooks, per-app hot-migration policies (stateless, config+data, database snapshot, media path, manual) with preflight, final delta, verification and rollback window, a stable owner endpoint with reconnect, and an HA page that shows health, term, last sync, RPO/RTO and each action.
- **Status:** Open - monitoring, keepalive, fencing and automatic failover are now real (1.1): `HaLeaseCore` (17 JVM tests) decides quorum, term, witness grants and fencing, `Ha` persists the term/owner per app and refuses to act on a stale term, `/cluster/heartbeat` exchanges terms before every decision, a returning primary must report the current term before it takes an app back, and the cluster page shows the mode, the needed majority, the term and a warning while a majority is missing. Still open: the replicated data copy and verified restore before a handover, the hot-migration policies, the stable endpoint, and a three-phone device run. A deliberate move already hands the lease over, so the old phone cannot reclaim the app.

### Appearance, navigation, identity, dock and guides need a professional rebuild

- **Report:** «للمظهر اضافة ايقونات و تحسينات و اعتماد الاسم الرسمي phone server و اسم المطور. و تغيير جذري لطريقة التنقل بين الاقسام و تسهيل التنقل و تسريع عمل التطبيق اعادة تقسيم و ترتيب جذرية … حتى لا يكون تكرار و سهولة التنقل و تنقل مباشر و ازرار واضحة و اختصارات سريعة … اعادة تنظيم جذرية لجميع الصفحات. كذلك تحسين dock. اعتماد فلسفة احترافية. للمظهر. اضافة تيمات. تحسين الخالية. (تسهيل الاستعمال و اضافة guid موحد و واضح و يرافق من 0 الى غاية الاعداد».
- **Cause:** 24 flat views sit inside seven accordion groups, several concepts are reachable from two places, 13 skins mix `homedroid-*` ids with novelty palettes, icons come from more than one family, and the guides are separate HTML blocks instead of one schema with progress and checks.
- **Fix:** planned as PLAN-1.1 §2 (seven destinations with tabs, breadcrumbs, pinned/recent, command palette, mobile bar, old-hash redirects), §3 (tokens, density, states, six professional themes plus high contrast, one icon family, official Phone Server naming with Mecheri Abdellatif as maintainer), §8 (Dock 2.0 tile library, layouts, preview, burn-in and wake) and §9 (one guide schema with automatic checks and a first-run wizard from zero to a configured server).
- **Status:** Open - tracked as roadmap items; only the plan and the code survey exist.

### AI and MCP need deeper control and an OmniRoute model

- **Report:** «اضافة تحكم اكثر في AI و MCP و اضافة موديل omniroute».
- **Cause:** a provider is a free-form URL/key pair with hand-typed model ids, there is no routing policy, no usage or cost view and no model discovery; MCP exposes tokens, an audit log and a tool catalogue but no per-tool permission matrix and no way to try a tool before trusting it.
- **Fix:** the AI half shipped in 1.0.18: the OmniRoute preset (self-hosted gateway at `http://192.168.1.10:20128/v1`, key required), an ordered routing chain per task stored in `AiConfig.chain` and tried by `Ai.proxyChat` after the requested model, optional per-provider input/output prices that drive the Usage & Cost view (`AiUsageCore`, `GET /api/ai/usage`, `POST /api/ai/usage/reset`, `POST /api/ai/chain`, `POST /api/ai/providers/<id>/prices`), and a model manager that lists downloads with Use and Delete. The MCP half also shipped in 1.0.18: a per-tool permission matrix (`mcpDisabledTools`) that hides a disabled tool from every client and the dashboard agent, a per-client request limit (0-600 per minute, HTTP 429), a test console that really runs read-only tools and validates the arguments of changing ones, and the existing copy-ready configs for Claude Code, Claude Desktop, Cursor, VS Code and opencode.
- **Status:** Fixed - needs device check: the JVM suite, `tests/dashboard-mock.test.cjs`, `tests/dashboard-redesign.test.cjs` and the i18n/roadmap/notes checks pass; a real MCP client and one tool call from the phone still need verification.

### The server stops when the screen turns off on vivo

- **Report:** «the app phone server stoped when screen off in vivo !!!»
- **Cause:** vivo's Funtouch OS suspends background apps aggressively; a foreground service alone is not enough without the OEM's autostart/background-activity allowance, and a `JobScheduler` watchdog can be deferred for a long time in Doze.
- **Fix:** `BootWatchdog` now arms a `setAndAllowWhileIdle` alarm as well as the periodic job, `BootCore.KEEPALIVE` wakes `BootReceiver` even in Doze, and the service re-arms it on every start so an OEM kill cannot disarm it. `OemCore` lists the vendor autostart/battery activities, `Power` offers only the ones the phone resolves, and Phone control has a **Keep the server running** card (`/api/phone/battery`) with the exemption request and per-screen buttons, delivered as notifications because background activity starts are limited. No permanent wake lock was added.
- **Status:** Fixed - needs device check: `OemCoreTest`, `BootCoreTest`, the full JVM suite and the Node suite pass, and the mock answers the new endpoint; only the vivo phone can prove the server survives screen-off.

### The icon did not change

- **Report:** «and icon not changed» and later «build better icon and set MA in it mecheri abdellatif».
- **Cause:** the first PNG render drew in a 256-unit space on a canvas sized for the target, so the phone was clipped and off-centre; the launcher vector and favicon still carried the old Homedroid house.
- **Fix:** the renderer now always draws in the 256-unit space and resizes at the end. The new mark is the maintainer's **MA** monogram inside the phone that serves, in a blue-to-teal gradient on a dark rounded square: `app/src/main/assets/favicon.svg`, `res/drawable/ic_launcher_fg.xml`, `launcher_bg`, and the four `site/img` PNGs from `tools/marketing/render-icon.py`.
- **Status:** Fixed - needs device check: the PNGs are regenerated and visually checked; the launcher icon changes only when the new APK is installed.
- **Superseded (1.0.16):** the MA monogram was replaced by the `phone-server-mark` icon; see the icon entry under 1.0.16.

### Phone Server Desktop was forgotten, and needs offline downloads

- **Report:** «do you know that you forget about phone server desktop» and «must ofre desktop intalation unclude in phone server "offline download" for each version».
- **Cause:** the 1.1 work has been phone- and dashboard-only; the desktop app has its own version and release assets, and neither the dashboard nor the site offers the installer for each published version as an explicit offline download.
- **Fix:** planned for 1.1 — the dashboard gets a Desktop card that names the user's platform and links the matching offline installer with its SHA-256, the site lists the desktop assets for every release, and the desktop windows are included in the recaptured screenshots.
- **Status:** Open - tracked as a roadmap item.

### HA must stay per app, with a professional cluster dashboard

- **Report:** «for ha only selected models or apps to be HA not all of them» and «add a better interface for HA controle and a best dashbord that contain more info real time network tools ... profesionel dashbord for HA cluster».
- **Cause:** HA is opt-in per app already, but the panel does not say what each app replicates or how healthy the members are, and there is no live view of heartbeats, leases and failovers.
- **Fix:** planned for 1.1 — per-app replication policy and failover settings, member cards with heartbeat age, RTT, version and health, quorum/witness state, per-app owner/term/sync/RPO, a lease and failover timeline, Sync/Migrate/Fail over/Rollback actions, and the network tools beside them.
- **Status:** Open - the lease and heartbeat work from this release is the base; the dashboard is still to build.

### IPCam needs media deletion and a better gallery

- **Report:** «add solution or button to delet vedios and photo in ipcam "and make a better galerry».
- **Cause:** the camera page records but gives no way to remove a clip or a photo, and the list is not a gallery.
- **Fix:** `DELETE /api/camera/files/<name>` on the phone removes exactly one capture inside the camera directory (name-validated, no path traversal). The dashboard gallery now shows thumbnails with preview/download and a delete button per capture behind a confirmation dialog, translated in English, Arabic and Portuguese (`tests/camera-delete.test.cjs`, mock DELETE endpoint, JVM + Node suites pass). Multi-select, free-space display and the empty-state polish are still to do.
- **Status:** Fixed - needs device check: confirmed on the mock and automated tests; real captures need the phone camera.

### Every service needs a name, and AdGuard DHCP must really work

- **Report:** «إضافة أسماء نطاقات شامل لجميع الخدمات و المكونات بطريقة تسمح بالوصول بسهولة باستخدام الشبكات المحلية او tailscale . و Adguard home و أن امكن توفير حل دمج خدمة DHCP او تفعيلها في Adguard home المهم خدمة تعمل».
- **Cause:** names exist only for the tailnet devices and named LAN devices that the 15-minute AdGuard sync publishes; individual modules have no stable hostname of their own, and nothing in the dashboard manages AdGuard's DHCP server. On unrooted Android, binding the DHCP port 67 is the hard constraint.
- **Fix:** planned for 1.1 — generate and publish a stable name per installed module and service, one Addresses page that lists them with copy and reachability, and DHCP settings in the dashboard with an explicit privileged-port check plus the router-DHCP alternative when the phone cannot bind 67.
- **Status:** Open - naming landed in 1.1: every installed module and the phone's own tools get a stable `<name>.home.arpa` and URL, listed on the Domains page with Copy/Open and a **Publish to AdGuard** button that writes rewrites for every address without touching hand-made ones (`ServiceNamesCoreTest`, Node and mock tests pass). Still open: scheduled publishing, reachability, camera/deploy names, and the DHCP work, which is only called working once a client gets a lease.

## 1.0.15 — 8 December 2026

### The server does not come back correctly after a reboot

- **Report:** «التطبيق بعد ان يتم اعتدة تشغيل الهاتف لا يعمل يجب ايجاد حل جذري بحيث يشتغل اليا مادام لديه صلاحيات المدير».
- **Cause:** only `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED` were handled, the receiver read settings before the phone was unlocked, and nothing restarted the server if Android or an OEM battery manager stopped it later.
- **Fix:** `BootCore` now decides every boot action (`BOOT_COMPLETED`, `LOCKED_BOOT_COMPLETED`, `USER_UNLOCKED`, `MY_PACKAGE_REPLACED`, the two OEM quick-boot broadcasts) and waits for unlock before touching credential-encrypted storage. A direct-boot-aware `BootReceiver` starts the service in a try/catch and always schedules `BootJobService`, a persisted 15-minute JobScheduler watchdog that starts the server again only when autostart is still on and it is not already running. The watchdog follows the setting from `MainActivity`, the dashboard and Android Settings.
- **Status:** Fixed - needs device check: `BootCoreTest` covers the boot matrix and the APK compiles, but only a real reboot on the phone proves the receiver and OEM battery policy.

### IPCam does not work despite camera permission

- **Report:** «ايضا هناك خلل في خدمة الكاميرا رغم انه يملك صلاحيات الوصول الى الكاميرا الى انها لا تعمل».
- **Cause:** `CameraService.onCreate` required both `CAMERA` and `RECORD_AUDIO`, so a phone that allowed only the camera silently stopped the service. The dashboard showed `needs phone setup` for every unavailable state, and enabling IPCam from the web only wrote a flag without ever starting the service.
- **Fix:** the camera now needs only `CAMERA`; the microphone permission is checked when the microphone is actually used and returns an actionable error. `POST /api/modules/camera/enable` arms the service (or reports the real exception), `/api/modules` and `/api/camera` return `cameraPermission`, `microphonePermission` and the specific `reason`, and the dashboard shows that reason. The Android camera toggle requests `CAMERA` first and asks for `RECORD_AUDIO` separately, so a denied microphone never blocks photos or video.
- **Status:** Fixed - needs device check: JVM and dashboard tests pass, but the camera itself needs a physical phone.

### Leaving a cluster and keepalive are unreliable

- **Report:** «ايضا خلل الخروج من الكلستر» and «eepalive ( ايضا هناك خلل».
- **Cause:** `leave()` cleared local state first and only then fired fire-and-forget removal calls, so a restart could cancel them and leave stale members on the other phones; peer liveness had no per-peer timestamp, so anything that stopped answering still looked like a valid HA node.
- **Fix:** leave now tells every phone through its known addresses before clearing local state and returns `told`/`failed` so the dashboard can report an unreachable member. Every peer keeps a `lastSeen` timestamp refreshed by the existing status probes (persisted at most once a minute), and HA only counts a phone as online for 90 seconds after its last answer. HA also probes the members on its 30-second watch, so a silent phone drops out without waiting for a dashboard visit.
- **Status:** Fixed - needs device check: `HaCoreTest`, `ClusterTest` and the Node suites pass, but leave/keepalive need two real phones.

### HA needs real per-app primary and automatic failover

- **Report:** «لا توجد طريقة فعلية تضمن و ضع ادوات ما تحت HA … اذا توقف العمل على الهاتف الرئيسي … ينتقل العمل اليا دون تدخل الى الهاتف الفرعي».
- **Cause:** the HA set followed only the cluster leader; it had no per-app primary/follower assignment, no health grace and no way to choose which phone serves which app.
- **Fix:** each HA app now has an optional primary phone stored on every member (`ha_primary`, synced through `/api/ha`). `HaCore.owner` keeps the app on the chosen primary while it answers, and falls back to the smallest online id when it does not; the primary reclaims the app when it returns. `/api/ha` reports `primary`, `owner` and `role`, and the cluster page lets the user pick the phone per app. With single-active on, followers still stop their copy and restore it on failover.
- **Status:** Fixed - needs device check: the ownership, failover and restore rules are unit-tested and the dashboard is covered, but the two-phone failover remains the acceptance test.

### Module credentials are missing or exposed in polled status

- **Report:** «بعض الخدمات و التي توفر صفحة الدخول لم يتم ادراج لها بيانات الدخول و ايضا تم اظهار بيانات الدخول لمعظم الموديل بطريقة خطيرة».
- **Cause:** several install scripts print generated passwords into daemon logs; `Dashboard.modules()` turns those log lines into a `notice` returned by the five-second `/api/modules` poll. Only a subset has the separate, no-store connection endpoint. Verified live: the AdGuard card returned its generated admin password in `notice`.
- **Fix:** 1.0.15 removes secrets from notices and routine logs (`SensitiveDataCore.redactLog` guards job logs, module notices and dashboard logs), adds one explicit no-store `/api/modules/<id>/connection` action with a label and a resolved username for AdGuard, Stalwart, Syncthing, Ntfy, Radicale, MinIO, Grafana, Mosquitto, Vaultwarden, qBittorrent and aria2, and clears the revealed secret when its dialog closes.
- **Status:** Fixed - needs device check: JVM and Node regression tests pass; confirming the real generated passwords needs a phone with those modules installed.

### Guides and module tools need one consistent, controllable design

- **Report:** «بالنسبة لل guid غير متناسق و غير موحد» and «بالنسبة للادوات لم يتم تسهيل طريقة عملها و لم يتم توفير زر توقيفها (او توقيف مؤقت)».
- **Cause:** guides and card actions grew independently; primary state, start/stop, open, connection and destructive actions have no shared order or vocabulary.
- **Fix:** one guide structure and one card action hierarchy: every module card shares Start/Pause (`modRunBtn`) and a single `modGuideBtn`, Start/Pause survives restarts, and installed cards are grouped Updates/Running/Stopped with update state kept in every group.
- **Status:** Fixed - needs device check: render/action tests pass; starting and pausing a real module needs the phone.

### Sidebar, Android update navigation and dock status are wrong

- **Report:** «في القائمة الجانبية ل control panel خلل بحيث لا تظهر الايقونة بشكل واضح و هناك خلل في الاسفل تماما»; «عند الضغط على زر update في قائمة setting في الواجهة الاولى للتطبيق يؤخذك الى مكان غير مناسب»; «في dock … لا يتم عرض حالة ال cluster و لا حالة العواتف الاخرى».
- **Cause:** under investigation in sidebar CSS/icons, Android settings navigation and the dock's cluster data source.
- **Fix:** sidebar icons and the sticky footer no longer double the border, the nav scrolls under a fixed footer and the collapse button uses a rotated chevron; Android Settings → Updates now opens the Updates page; the dock cluster tile reports peer reachability and leader state through a 30 s cached `membersJson()`.
- **Status:** Fixed - needs device check: dashboard render tests pass; the sidebar/dock appearance and the Android navigation need the phone.

### GitHub identity, screenshots and language reporting need review

- **Report:** «ايضا في GitHub يوجد تحديث لغة راجعه . ايضا في صفحة ال GitHub غير متوافقة مع تطبيقي صور لا تنتمي الى تطبيقي. يجب مراجعة repo كاملة خاصة الصور و مطابقته مع التطبيق الحالي و التعريف و المحتويات».
- **Cause:** inherited screenshots and metadata have not all been audited against the Phone Server product; language classification also needs an explicit generated/vendor policy.
- **Fix:** dashboard/phone screenshots were recaptured from the current mock, the rebrand was finished across the Android app, dashboard, desktop companion, site, issue templates and guides (Phone Server naming, author credit to Mecheri Abdellatif, Desktop eyebrow, JSON-LD author, stale 0.9.x copy and old desktop asset names), and `.gitattributes` marks docs/site as documentation and vendor/native trees as vendored so GitHub reports the Kotlin app truthfully.
- **Status:** Fixed - verified: the site carries the 1.0.16 copy and author credit, the desktop assets are named `phone-server-desktop-1.0.16-*`, and the 1.0.16 release carries the recaptured images; GitHub language stats update from `.gitattributes` on the next report.

### Phone-application control is incomplete and screens are disorganised

- **Report:** «لم يتم توفير ميزة الاصتحكم في تطبيقات الهاتف عبر phone server. بنية غير منظمة و تكرار و ترتيب سيء».
- **Cause:** app usage, power and Shizuku actions exist, but launch/control/permission guidance and screen organisation are split across surfaces.
- **Fix:** one Phone control surface now lists every launchable app with Open/Limit/Stop/Info, search and All/Recently-used chips, and keeps power profiles and optional access cards beside it; duplicate guide/usage buttons were removed from the power card.
- **Status:** Fixed - needs device check: `filterApps`/`launchCommand` and the dashboard render/action tests pass, and the usage list was verified on the phone; launching via Shizuku still needs a check.
- **Device check (8 Dec 2026, 1.0.15):** `/api/status` reports version `1.0.15`, code `10015`, `running: true` after the in-app update. `/api/phone/apps` returned 8 launchable apps with `access: true` (Camera, Files, Phone Server, Photos, Play Store, Settings, Shizuku, SIM 1 Toolkit). `/api/modules` reports 25 modules, all with Arabic descriptions; `/api/firewall` reports 4 scopes and 4 presets; `/api/update` is idle with latest `1.0.15`. Two-phone HA failover is still untested.

### Modules need status groups, updates and Arabic

- **Report:** «ترتيب و تنظيم modules غير منطقي و تقسيمهم حسب الحالة غير موحود و تضمين التحديث غير متوفر. و كذءلك ترجمتهم الى اللغة العربية غير متوفرة».
- **Cause:** installed-first/category ordering does not provide one consistent running/stopped/update state model; module descriptions and connection copy are mostly English.
- **Fix:** installed modules are grouped Updates/Running/Stopped with update state in every group, guides and Start/Pause share one control, and all 25 `apps.json` entries carry `i18n.ar.description`; the dashboard renders module text in the selected language with English fallback.
- **Status:** Fixed - needs device check: dashboard, mock, catalogue-parity and `AppsTest` suites pass; the Arabic metadata needs an on-device visual pass.

### Firewall is unclear and does not cover enough

- **Report:** «خدمة firwall تعاني جدا غير واضحة و غير شاملة و غير كافية يجب تحديث مبهر لها».
- **Cause:** only dashboard and Caddy web scopes exist; the page does not explain coverage, defaults or exposure of direct module ports, and has no safe presets.
- **Fix:** coverage cards explain each scope, presets add allow rules only (deny still wins), module ports are listed with their exposure, a live verdict warns about unsaved changes, and `/api/firewall/simulate` shows the result before saving; the page states that unrooted Android cannot filter arbitrary sockets.
- **Status:** Fixed - needs device check: `FirewallCore` JVM tests pass; real reachability needs the phone.

## 1.0.14 — 7 December 2026

### Complete what 1.0.13 left open

- **Report:** «اكمل ماتبقى كاملا» — finish everything that remains, fully, after 1.0.13.
- **Cause:** the 1.0.13 release closed its own fixes but deliberately left roadmap items open:
  Device Admin, Forgejo, per-project MCP tokens, the opencode card, LAN names/gateway discovery,
  single-active HA, and part of the Arabic dashboard copy.
- **Fix:** 1.0.14 ships all of them. Device Admin (`PhoneAdminCore` + `PhoneAdmin` receiver,
  `Phone control` card, `device_admin` MCP tool), project-scoped tokens stored as SHA-256 hashes
  with create/revoke over `/api/mcp/tokens`, the `opencode` tab and its config snippet, gateway
  discovery with persisted LAN names published to AdGuard Home as `<name>.home.arpa`, opt-in
  single-active HA that stops followers and restores them via `ha_stopped`, Forgejo in the
  catalog, and the new dashboard copy in English, Arabic and Portuguese. Each guard has a JVM
  test (`PhoneAdminCoreTest`, `McpCoreTest`, `HaCoreTest`, `AppsTest`) and the dashboard keys are
  parity-checked in `tests/dashboard-redesign.test.cjs`.
- **Status:** Fixed — needs device check: the release APK and administrator activation are verified,
  and a project token was created, used and revoked on the phone. The three administrator actions
  and the two-phone HA failover still need the phones.
- **Device check (8 Dec 2026, 1.0.14):** `/api/update` reports version `1.0.14`, code `10014`,
  state `idle`, latest `1.0.14`; `/api/status` reports `running: true`. `/api/phone/admin` reports
  `active: true`, `owner: false`, with lock, wipe and password reset available. A temporary token
  for `phone-server` listed exactly the seven project tools; `get_status` was refused as
  `Unknown tool`, and revoke left the token list empty. HA reports no cluster, so failover remains
  untested.

### Dashboard HTML was double-encoded while editing

- **Report:** found while working on 1.0.14: the dashboard copy started showing `Â·` and `â€”`
  after a bulk edit.
- **Cause:** a PowerShell rewrite wrote `dashboard.html` back as Windows-1252 after reading it as
  UTF-8, so every non-ASCII character was encoded twice.
- **Fix:** the file was decoded back to UTF-8 from the modified bytes and `tests/encoding.test.cjs`
  (which already covers `.html` and `.js`) passes again; later edits use the editor tools rather
  than shell rewrites.
- **Status:** Fixed — verified by the encoding guard and the Node suites.

## 1.0.13 — 7 December 2026

### Illogical battery consumption

- **Report:** «ملاحظة استهلاك غير منطقي للبطارية يجب إجراء مراجعة شاملة وتنظيم وحل تقني متكامل
  للاستهلاك.»
- **Cause:** two permanent locks were the app's own fault. `ServerService` acquired a partial CPU
  wake lock and a `WIFI_MODE_FULL_HIGH_PERF` Wi-Fi lock when it started and kept both until the
  server was stopped, so the CPU could not deep-sleep and the radio never entered power save even
  with no dashboard or job running. The review also found avoidable repeats: `/proc` was scanned
  on every overview request, network interfaces were enumerated every two seconds on the home
  screen, AdGuard client names were reconciled every minute with a `tailscale status` process, and
  the desktop acknowledgement timer woke four times a second.
- **Fix:** `ServerPower` (policy in `ServerPowerCore`) now holds the locks only while charging,
  while an install/update/deploy/restore/backup is running, or when the **Ultimate** profile is
  selected, and uses `WIFI_MODE_FULL` instead of high-performance; on battery with no job both are
  released under the other profiles. `Jobs` reports job start/end to it, `BackupJob` reports
  a backup, and the camera keeps its own partial lock only while live view, monitoring or a capture
  is active. `/proc` metrics are cached for 2 s, network addresses for 15 s, AdGuard sync runs
  every 15 min and only while AdGuard is running, and the desktop acknowledgement sweep runs once a
  second. The full table, the Doze trade-off and an `adb dumpsys batterystats` procedure are in
  [`BATTERY.md`](BATTERY.md).
- **Status:** Fixed — needs device check: the policy and the JVM tests pass, but the 24-hour
  `batterystats` trace on a physical phone is still the proof. On battery with the screen off under
  **Balanced**, `power_status.server.held` must be `false`; charging must make it `true`; selecting
  **Ultimate** on battery must make it `true` again.
- **Device check (7 Dec 2026, build `e0b32e0f…`):** the signed APK installed on the OnePlus CPH2585
  (Android 14). On battery, screen on, **Balanced**, `power_status.server` returned `held: false`,
  `wakeLock: false`, `wifiLock: false`, `charging: false`; CPU load fell to 0.0% and CPU temperature
  from 66.4 °C to 56.8 °C. Charging, a running job, **Ultimate** and the 24-hour trace remain.
- **Device check (8 Dec 2026, 1.0.14):** on battery at 70%, screen on, **Balanced**, no job or
  backup, `/api/power` again returned `server.held: false`, `wakeLock: false`, `wifiLock: false`,
  `wifiMode: "full"`, with reason `screen on, on battery`. The 24-hour `batterystats` trace remains.

### Keep a notebook of faults and notes

- **Report:** «أنشئ دفتر ملاحظات وأعطال حتى لا تُنسى الملاحظات أثناء المهام» — create a notebook of
  faults and notes so nothing reported is forgotten between tasks.
- **Cause:** fixes, complaints and small remarks were only in the chat and in `ROADMAP.md`, which
  tracks features rather than reports; a remark without a feature could be lost when a session
  ended.
- **Fix:** `docs/NOTES.md` is the ledger. Every report gets its own section with the reporter's
  words, the cause, the fix and a status (`Open`, `Fixed — needs device check`, `Fixed — verified`).
  `AGENTS.md` requires reading it before work and updating it in the same change, and
  `tests/notes.test.cjs` keeps the current release section and the four fields in place.
- **Status:** Fixed — the ledger is live and linked from the repository rules and the changelog.

### Corrupted symbols in the Android app (the "cross" in the Network card)

- **Report:** «هناك خلل في بطاقة network يظهر داخلها صليب (أنا مسلم هذا يغيضني) لا أريد أن يتم عرض
  مثل هذا الأمر ويجب تصحيحه.» The screenshot also shows `28 Â°C` and `â†‘ 14 KB/s`.
- **Cause:** the Kotlin sources were saved as UTF-8 **twice** (UTF-8 bytes read as Windows-1252 and
  saved again). `↓`/`↑` became `â†“`/`â†‘`; the dagger-like `†` inside that sequence is the "cross".
  The same corruption produced `Â°C`, `Â·`, `â€”`, `Ã©`, and turned the `──` job prefix into `────`.
- **Fix:** decoded every mojibake run back to its real character across the Kotlin sources, resources,
  dashboard and tests, restored the job-log prefix, and added `tests/encoding.test.cjs` so a
  double-encoded source fails the test suite instead of reaching a phone.
- **Status:** Fixed — verified by the encoding guard, the JVM suite and the rebuilt APK's resources.

### Internet speed test failed with exit 127

- **Report:** the speed test stopped with `env: can't execute 'curl': No such file or directory`.
- **Cause:** the Alpine root kept the module's "enabled" flag but lost the `curl` binary (an older
  install, or a trimmed proot root), and the job ran without checking.
- **Fix:** each network job checks its binary with `command -v` and reinstalls only the missing
  package (`curl`, `bind-tools`, `iputils-ping`, `nmap`, `traceroute`, `whois`, `iperf3`). The
  speed test also gets 120 s instead of 60. Guarded by `NetworkCoreTest`.
- **Status:** Fixed — needs a run on the phone with a broken root to confirm the install message.

### Camera pairing for Wi-Fi Direct was hard to find

- **Report:** «الاقتران المباشر عبر الكاميرا لواي فاي دايركت في مكان بعيد جداً.»
- **Cause:** the join QR was in a card below the network, proxy and client cards.
- **Fix:** the **Join with a camera** card is now the first card under the page header, and a
  **Join with a camera** button in the header opens the same code in a dialog with the network name
  and a copy-passphrase action. English, Arabic and Portuguese labels are in `dashboard-i18n.js`.
- **Status:** Fixed — needs a scan with a second phone.

### Direct Share had no way to change language without leaving

- **Report:** «واجهة direct share لا تسمح أو لا تعرض القائمة الجانبية بحيث أتمكن من تغييرها دون
  الخروج.»
- **Cause:** Direct Share is a standalone page (other devices open it without signing in), so it has
  no dashboard sidebar, and it only followed the browser language.
- **Fix:** its header now carries a **Dashboard** link and a language selector (English, Português,
  العربية) that switches in place, saves `hd.lang` and keeps the current invitation. The page is
  fully translated to Arabic, including RTL. Guarded by `tests/direct-share.test.cjs`.
- **Status:** Fixed — needs a two-device check.

### Version shown by the phone

- **Report:** «هل آخر نسخة هي 1.0.13؟ التطبيق يعرض 1.0.13.»
- **Cause:** a 1.0.13 build was installed during testing, but no 1.0.13 release existed on GitHub;
  the phone therefore showed a local build that predates the final fixes.
- **Fix:** 1.0.13 is the release target and now contains every fix above. Because Android sees the
  same version code, the in-app updater will report "up to date"; use **Updates → Force update to
  latest** (or install the release APK) to replace the local build.
- **Status:** Fixed — the published 1.0.13 APK is the final build.

### Module switches moved the page

- **Report:** starting or stopping a module jumped the page and lost the focused switch.
- **Cause:** the module list was redrawn and focus fell back to the document.
- **Fix:** `drawModuleList()` saves `scrollY` and the active `data-act`/`data-id`, then restores
  focus with `{preventScroll: true}` and the old scroll position. Guarded by
  `tests/dashboard-redesign.test.cjs`.
- **Status:** Fixed — verified in the dashboard test and on the phone.

## Earlier reports (already closed)

- 1.0.12/1.0.13 — package rename to `dev.phoneserver` needs a one-time backup → uninstall → install
  → restore; the comprehensive backup format and its verification are in `docs/ROADMAP.md`.
- 1.0.12 — Direct Share got the Phone Server brand, one **Choose files** control, a selection
  summary, a one-time invitation fallback and the LAN-only note.
- 1.0.11 — MCP address, phone-control guide and Shizuku behaviour documented in the dashboard.
