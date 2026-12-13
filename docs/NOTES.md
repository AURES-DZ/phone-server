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

## 1.0.44 — 13 December 2026

### «الخلل ما زال في sidebar في نسخة الهاتف» — إعادة تصميم جذرية
- **Report:** «أيضا الخلل مزال في sidebar في نسخة الهاتف. اريد ان تعالج المظهر و المكونات جذريا للـ sidebar».
- **Cause:** في نسخة الهاتف كان `.side` نفسه هو الذي يُمرَّر (`overflow-y: auto`)، بينما `.side .nav` و`.side-foot`
  كانا `flex-shrink: 0`؛ فالقائمة والفوتر يتحركان مع الصفحة كلها بدل أن يُمرَّر الناف فقط، فيختفي الفوتر
  أو «يقفز» عند أسفل الصفحة، خاصة على الشاشات القصيرة.
- **Fix:** drawer عائم بحواف دائرية (`--radius-lg`، هامش 10px، احترام safe-area)؛ `.nav` فقط هو الذي يُمرَّر
  (`flex: 1 1 auto; min-height: 0; overflow-y: auto`)، الهيدر `position: sticky; top: 0` والفوتر
  `flex-shrink: 0` بفاصل خاص؛ صفوف 44px بحواف دائرية، خلفية ضبابية، حركة دخول بـ scale/fade، وفي RTL
  ينزلق من اليمين. الملف: `dashboard.html`؛ الحارس: `tests/sidebar-mobile-css.test.cjs`.
- **Status:** Fixed — needs device check (لم تُجرَّب بعد على شاشة الهاتف فعليًا).

### HTTPS على اسم ts.net: /mcp وAdGuard وOpenCode
- **Report:** «another pb all https not working only https://phone-server-p.tail3d28bc.ts.net but /mcp and :3000 and :4096».
- **Cause:** Tailscale يخدم HTTPS على اسم tailnet فقط على المنافذ 443/8443/10000؛ لذلك
  `https://<name>:3000` و`:4096` مستحيلة بنيويًا، و`/mcp` يحتاج ترويسة Bearer (المتصفح يعطي 401).
- **Fix:** `TailscaleServeCore.extraMounts` تُثبّت `/mcp` صراحة على 443، وAdGuard على `:8443`، وOpenCode
  على `:10000` عند تثبيتهما؛ و`serve reset` يمسح كل شيء عند إيقاف Serve/Funnel. على الـ tailnet تبقى
  الوحدات على `http://100.x.y.z:3000/4096`. الملفات: `TailscaleServeCore.kt`، `Tailscale.kt`؛
  الحارس: `tests/tailscale-serve.test.cjs`.
- **Status:** Fixed — needs device check (يحتاج تأكيد أن Tailscale يقبل المنفذين 8443/10000 على هذا الـ tailnet).

### المشرف: لا يتوقف نهائيًا + لا عمليات يتيمة تحتجز المنافذ
- **Report:** «pb in opencode» / «adguard not working» بعد `restart_server`، مع `Failed to start server. Is port 4096 in use?`
  و`session_storage … err=timeout`.
- **Cause:** أطفال proot يبقون أحياء بعد قتل المتتبِّع، فيحتجزون المنفذ/قفل قاعدة البيانات؛ وبعد `gave up`
  كان خيط المراقبة يعود نهائيًا فلا إعادة محاولة أبدًا.
- **Fix:** `GIVEUP_RETRY_MS` (5 دقائق) يجعل الاستسلام فترة انتظار ثم إعادة محاولة، و`runOnce` يقتل مجموعة
  العمليات القديمة (`Os.kill(-stale, SIGKILL)`) قبل كل تشغيل. الملفات: `Supervisor.kt`، `SupervisorCore.kt`؛
  الحارس: `tests/supervisor-selfheal.test.cjs`.
- **Status:** Fixed — needs device check (الإصلاح المباشر تحقق منه عبر MCP؛ الكود يحتاج تشغيلًا على الهاتف).

### جهاز أحمر في قائمة عملاء AdGuard
- **Report:** «يمكنك الاطلاع على log query أيضًا هناك جهاز يظهر باللون الأحمر في قائمة الأجهزة العملاء».
- **Cause:** غير محدد بعد — فحص مباشر عبر `/control/clients`: ستة عملاء مسمّين، كلهم `use_global_settings: true`
  وليس أي منهم `disallowed`؛ `auto_clients` فقط 127.0.0.1/::1؛ و`/control/status` يعطي
  `stats.total_queries: null`.
- **Fix:** لم يُنفَّذ بعد — مسجّل في `docs/ROADMAP.md` (1.0.44) مع الخطوة التالية: تحديد العميل الذي يعرضه
  AdGuard بالأحمر (الأرجح عميل نُشر اسمه ولم يستعلم قط) وإيقاف نشره أو وسمه.
- **Status:** Open.

## 1.0.43 — 13 December 2026

### «خلل عاجل: AdGuard Home متوقف — افحص عبر MCP» — crash loop على sessions.db + إيقاف الحماية
- **Report:** «هناك أيضًا خلل عاجل: اتصل عبر MCP لترى حالة AdGuard Home … http://10.112.249.193:8800/mcp».
- **Cause:** (تم التحقق مباشرة على الهاتف) ملف `/var/lib/adguardhome/data/sessions.db` فسد (`file is not a database`)،
  وكانت العملية 13675 عالقة وتُقفل الملف؛ فكل إعادة تشغيل جديدة فشلت بـ `session_storage: opening db … err=timeout`
  حتى أوقف المشرف المحاولات (`gave up after 6 quick exits`)؛ وبالإضافة كان `protection_enabled: false` في `AdGuardHome.yaml`
  ( والـ watchdog أرجع 404 على `/control/protection/enable` في هذا الإصدار من AdGuard).
- **Fix:** (مباشر على الهاتف) عزل يدوي لـ `sessions.db` (نسخة `sessions.db.corrupt-20261213`)، تفعيل `protection_enabled: true`
  في الـ YAML، إعادة تشغيل الخدمة — النتيجة: `doubleclick.net → 0.0.0.0` وexample.com يعمل، وwatchdog `ok:true`.
  (code) أضيف للـ watchdog إصلاح ذاتي: `crashLoopInLog` يكتشف علامات الـ crash loop في ذيل `adguard.log`،
  و`quarantineSessionsDb` يعزل `sessions.db*` (لا يحذف) ويعيد تشغيل الخدمة؛ و`enableProtection` كبديل في الـ YAML
  عندما يرفض الـ API مسار `/control/protection/enable`.
  الملفات: `AdGuardWatchdogCore.kt`، `AdGuardWatchdog.kt`، `AdGuardWatchdogCoreTest.kt`، `tests/adguard-watchdog.test.cjs`.
- **Status:** Fixed — verified live on the phone via MCP (service running, DNS 1053 answering, ads blocked,
  DoH/DoT 8443/8854 listening, watchdog ok:true with no problems).

### «الكونترول بانال ما زالت ثقيلة جدًا وتأخذ وقتًا» — أداء لوحة التحكم
- **Report:** «بالنسبة للكونترول بانال أؤكد لك إنها ما زالت ثقيلة جدًا وتأخذ وقت يجب تصحيحها».
- **Cause:** كل دورة poll كانت تجلب `api('settings')` مع بيانات الصفحة على كل الصفحات، و`renderOverview`
  كانت تعيد رسم الـ inspector والomma والودجات كل 5 ثوانٍ حتى لو لم تتغير البيانات.
- **Fix:** كاش `settings` لمدة 30 ثانية (`settingsCached`؛ يُبطل عند أي طلب كتابة ودائمًا على تبويب الإعدادات)،
  وتخطٍّ لإعادة الرسم عند تشابه بيانات الـ overview (`ovSig`). الملف: `app/src/main/assets/dashboard.html`.
  Guarded by `tests/dashboard-refresh-parallel.test.cjs`.
- **Status:** Fixed — needs device check (قياس زمن الفتح على الهاتف)؛ يبقى suspect: تحليل ملف 1 MB في WebView.

### «sidebar تعاني من خلل في الظهور عندما تكون الصفحة في الأسفل»
- **Report:** «sidebar تعاني من خلل في الظهور عندما تكون الصفحة في الأسفل».
- **Cause:** الـ `.side` على سطح المكتب كان يتمدد لطول الصفحة كلها (grid stretch)، ففوتر الشريط والـ fade
  الخاص بالقائمة لا يظهران إلا عند الوصول إلى آخر الصفحة.
- **Fix:** `.side` أصبح `position: sticky; top: 0; height: 100dvh` — القائمة تمرر داخل الشريط (مع الـ fade)
  والفوتر ثابت أسفل الـ viewport دائمًا. الملف: `app/src/main/assets/dashboard.html`. Guarded by `tests/nav-scroll.test.cjs`.
- **Status:** Fixed — needs device check؛ layout الـ topbar يتجاوز الارتفاع (56px) كما هو.
### «واجهة التطبيق لا تملك صفحة Cluster بداشبورد احترافي، ولا تحكم احترافي دون دخول الكونترول بانال»
- **Report:** «واجهة التطبيق لم يتم إضافة صفحة خاصة بالكليستر مع داشبورد احترافي، وصفحة التطبيق لا توفر تحكم احترافي دون الدخول إلى control panel».
- **Cause:** واجهة التطبيق Native (MainActivity) محدودة؛ لوحة الويب داخل التطبيق (DashboardActivity) تفتح صفحة واحدة فقط دون quick controls.
- **Fix:** planned — needs a decision on scope (native cluster page vs in-app dashboard shortcuts).
- **Status:** Open.

## 1.0.42 — 13 December 2026

### «النسخة 41 لا تثبت خلل في التثبيت» — التثبيت يفشل بلا سبب concepto
- **Report:** «النسخة 41 لا تثبت خلل في التثبيت» — رفع APK من لوحة Phone Control يفشل بلا رسالة مفهومة.
- **Cause:** جلسة `PackageInstaller` كانت تُنشأ بلا فحص مسبق لـ `canRequestPackageInstalls()`،
  ففشل مفتاح «تثبيت التطبيقات غير المعروفة» كان يظهر كخطأ غامض؛ و`STATUS_PENDING_USER_ACTION`
  كان يستدعي `startActivity` من تطبيق في الخلفية (يَمنعه أندرويد) بلا إشعار بديل؛ ورسائل `STATUS_FAILURE_*`
  كانت غير مفسَّرة؛ وزر «Allow installs» لم يُخبر إن المفتاح مفتوح أصلًا.
- **Fix:** فحص `canRequestPackageInstalls()` قبل إنشاء الجلسة برسالة صريحة، و`setAppLabel` +
  `USER_ACTION_NOT_REQUIRED` على Android 12+، و`InstallResultReceiver` يعرض toastًا لكل حالة فشل
  وإشعارًا عالي الأولوية يفتح شاشة التأكيد عند `PENDING_USER_ACTION` مع تلميح المفتاح عند غيابه،
  وردّ `install-permission` يعيد `allowed`، وسلسلة نصوص جديدة (en/ar/pt-BR). الملفات:
  `PhoneControl.kt`، `Dashboard.kt`، `strings.xml` ×3، `dashboard.html`، `dashboard-i18n.js`.
- **Status:** Fixed — needs device check — guarded by `tests/phone-apk-install.test.cjs`; the actual
  install on a real phone (with and without the "install unknown apps" switch) is still unverified here.

### «خلل آخر في control panel: عند تحديث البيانات آليًا يتم نقلي إلى أعلى الصفحة، وما زال هناك خلل sidebar»
- **Report:** «خلل آخر في control panel نسخة 40/41: عند تحديث البيانات آليًا يتم إعادة تحميل الصفحة
  وتغيير المكان بحيث أكون أسفل الصفحة فيتم آليًا نقلي إلى أعلاها. ما زال هناك خلل sidebar».
- **Cause:** `openNavGroup()` وعرض علامة `aria-current` كانا يستخدمان `scrollIntoView({block:'nearest'})`
  على عناصر القائمة، فيُمرِّر المستعرض النافذة كلها لا قائمة الـ sidebar فقط؛ فكل استعلام poll أو
  hashchange كان يسحب القارئ إلى الأعلى.
- **Fix:** دالة `scrollNavTo()` جديدة تعدّل `scrollTop` الخاص بـ `.side .nav` فقط، واستُبدلت بكلا
  الاستدعاءين؛ `route()` ما زال يعيد التمرير عند تغيّر الصفحة فقط، و`refresh()` لا يلمس التمرير
  أو الـ hash أو إعادة التحميل. الملف: `app/src/main/assets/dashboard.html`.
- **Status:** Fixed — guarded by `tests/nav-scroll.test.cjs` (no nav `scrollIntoView`, refresh never
  scrolls/reloads); needs one on-phone scroll check while polling runs.

### «أوراق الحوار السفلية تتجاوز نصف القطر المخصص» — radius ثابت 22px
- **Report:** (متابعة لطبقة الهاتف في 1.0.41) كانت أوراق الحوار السفلية تستخدم نصف قطر ثابتًا.
- **Cause:** `dialog:not(.slideover):not(#commandPalette)` had `border-radius: 22px 22px 0 0` and no
  top padding, ignoring the theme radius preference.
- **Fix:** `border-radius: var(--radius-lg) var(--radius-lg) 0 0`, `padding-top: 18px`, and
  `.dlg-head { padding-top: 8px }` so the grab handle has room. Guarded by
  `tests/mobile-appearance.test.cjs`.
- **Status:** Fixed — verified by tests; visual check on a phone still pending.

## 1.0.41 — 13 December 2026

### «استخدم أفضل المهارات؛ أريد أفضل مظهر وتوافق مع شاشة الهاتف» — شريط علوي حقيقي وشريط سفلي وأوراق سفلية
- **Report:** «استخدم أفضل المهارات اريد أفضل مظهره و توافق مع شاشة الهاتف».
- **Cause:** طبقة 1.0.40 جعلت الصفحة لا تفيض أفقيًا، لكن شريط الهاتف العلوي كان يكرر اسم التطبيق ويترك مساحة ضيقة للعنوان، وشريط التنقل السفلي كان يبقى ظاهرًا فوق درج التنقل لأن `[hidden]` خسر أمام `display:flex`، ونوافذ الحوار كانت تتمركز في منتصف الشاشة بعيدًا عن الإبهام، ولوحة الأوامر كانت تُدفع أسفلها لوحة المفاتيح. كما كانت العناوين الثانوية بأحرف كبيرة، وغابت تغذية اللمس وألوان شريط المتصفح.
- **Fix:** أُضيفت طبقة نهائية للهاتف فقط: شريط علوي شبه شفاف يعرض اسم الصفحة الحالية (والعلامة تبقى في الدرج)، ودرج سفلي بخمسة اختصارات مع أيقونة نشطة داخل كبسولة، وأوراق سفلية بمقبض ومساحة آمنة للحوارات، ولوحة أوامر ملء الشاشة، وعناوين صفحة متوازنة وأقسام بحروف عادية، وتغذية ضغط عند اللمس، وظل للشريط يظهر عند التمرير، و`interactive-widget=resizes-content`، و`theme-color` يتبع السمة. أُصلح إخفاء الشريط السفلي عند فتح الدرج، وأصبح لا يظهر فوق شاشة الدخول، وأُخفيت مسارات التنقل المكررة.
- **Status:** Fixed — guarded by `tests/mobile-appearance.test.cjs` (viewport, app-bar title, dock hidden rule, sheets, safe areas, touch) plus `tests/mobile-dashboard.test.cjs` and `tests/dashboard-syntax.test.cjs`; still needs a physical-phone check in light, dark and RTL, and with the keyboard open.

### «فكر جيدًا فيما تبقى؛ أريد حلولًا مذهلة» — رموز MCP متعددة بصلاحيات حقيقية
- **Report:** «فكر جيدا فيما تبقى اريد حلول مذهلة»، مع بقاء بند «MCP: رموز متعددة بنطاق وقواعد عناوين/نطاقات وإعدادات متقدمة وجدول استخدام» مفتوحًا.
- **Cause:** `McpCore.ScopedToken` كان يحمل اسمًا ومشروعًا وتجزئة فقط؛ لا انتهاء ولا قيود عناوين ولا أدوات ولا إحصاءات، وكل رمز مشروع كان يرى أدوات المطور حصرًا.
- **Fix:** أضيف إلى `ScopedToken` نطاق مشروع اختياري، ودور قراءة/كامل، وقائمة أدوات، ومدة حياة يفرضها الخادم، ونطاقات IPv4/IPv6، وإلغاء، و`uses/lastUsed`؛ ويُخزَّن SHA-256 فقط ويُقارن بزمن ثابت. `Mcp.handle` يرفض الرمز المنتهي/المحجوب/خارج العناوين قبل أي أداة، و`McpCore.toolAllowed` يفرض الدور والقائمة. صفحة MCP تعرض النطاق والدور والانتهاء وآخر استخدام وتنشئ الرمز وتنسخه مرة واحدة.
- **Status:** Fixed — guarded by `McpCoreTest` (expiry, address ranges, tool allow-list) and `tests/mcp-tokens.test.cjs`; needs one live client round-trip on the phone. Limit: an already-open SSE stream keeps its session until it reconnects after expiry.

### «ثبّت التطبيقات من لوحة التحكم» — رفع APK متدفق إلى مثبّت أندرويد
- **Report:** بند Phone Control المفتوح: «أوامر ADB/Shizuku الجاهزة وتثبيت/حذف التطبيقات من لوحة التحكم».
- **Cause:** لم يكن هناك مسار تثبيت في اللوحة، وحد الطلب العام في `Http.kt` ميغابايت واحد، فحتى لو أضيف المسار لكان APK بحجم 60 MB يُرفض أو يُحمَّل كاملًا في الذاكرة.
- **Fix:** `PhoneControl.installApk(name, size, write)` يفتح جلسة `PackageInstaller` ويكتب البايتات مباشرة من `Request.bodyTo` إلى الجلسة، مع فحص توقيع PK، وسقف 300 MB، و`abandonSession` عند الفشل، وشاشة «السماح بالتثبيت» مرة واحدة، ومستقبل نتيجة يخبر المستخدم. أضيفت أزرار الأوامر الجاهزة (بطارية/تخزين/ذاكرة/تشغيل/عمليات/Wi-Fi/Doze/حركات) بجانب صندوق Shell.
- **Status:** Fixed — guarded by `tests/phone-apk-install.test.cjs` and `tests/dashboard-syntax.test.cjs`; needs a real install on the phone, including the system confirmation and the “allow installs” switch.

### «رتّب لقطات IPCam وشاركها، وأصلح شبكة الواي فاي» — ترتيب ومشاركة وإصلاح
- **Report:** بنود IPCam («ترتيب، تحكم بالصورة/الفيديو، حذف/مشاركة/بث») والـ Wi-Fi repeater («صيانة، سرعة، عدد الأجهزة، إعدادات متقدمة») بقيت مفتوحة.
- **Cause:** كان الترتيب يُعاد فرضه أبجديًا من الخادم كل طلب، ولم تكن هناك مشاركة من المتصفح، وكان إصلاح الشبكة يتطلب إطفاءها وتشغيلها يدويًا، والسرعة كانت رقمًا لحظيًا بلا تاريخ.
- **Fix:** `CameraOrderCore` + `POST /api/camera/order` يحفظان ترتيب المستخدم ويحذفان الأسماء المفقودة، وأزرار أعلى/أسفل تعيد الترتيب فورًا، وزر مشاركة يستخدم `navigator.share` بالملف أو ينسخ الرابط. والـ repeater أضاف `restart` (إعادة بناء الشبكة بالإعدادات نفسها وتصفير تأخير المحاولة) ورسمًا لسجل السرعة بجانب جدول الأجهزة المباشر.
- **Status:** Fixed — guarded by `CameraOrderCoreTest`, `tests/camera-order.test.cjs` and `tests/repeater-maintenance.test.cjs`; needs an on-phone share sheet and a repeater restart check.

### بقية الطلبات الكبيرة — خطة صريحة، بلا ادعاء إنجاز
- **Report:** مكالمات MirrorCast الجماعية، وإعادة بناء Cluster وDesktop وAI وUpdates/Settings وDock، وتحديث Alpine، وعقد Linux/Windows.
- **Cause:** كل واحدة تحتاج خدمة إشارات أو عتادًا أو إعادة تصميم كاملة، ولا يمكن التحقق منها في هذه الجلسة (لا Android SDK محليًا ولا جهاز).
- **Fix:** بقيت `[ ]` في `docs/ROADMAP.md`، مع تحديد ما تحتاجه صراحة؛ لم يُنفَّذ منها شيء في 1.0.41 ولم يُدّعَ خلاف ذلك.
- **Status:** Open — planned for 1.0.42+.

## 1.0.40 — 13 December 2026

### «بطء فتح لوحة التحكم، وتراكب العناصر، وتنقل لا يعود للأعلى» — إصلاحات واجهة الهاتف
- **Report:** «لوحة التحكم بطيئة في الفتح/الاستجابة»، «أعد ترتيب كل الصفحات لتتناسب مع عرض الهاتف وامنع تراكب العناصر»، «عند سحب/تغيير الواجهة تعود لعرض المحتوى من الأعلى»، «الـ Sidebar لا يغطي الشاشة كاملة ولا يظهر أعلاه عند التمرير، وخلل الأيقونة/الأسفل»، و«أزل زر deployment الذي يظهر في كل الأقسام».
- **Cause:** طبقات CSS قديمة تتنافس على `min-width` والارتفاع؛ الـ sidebar كان `position: sticky` بمنطقة تمرير ثانية فظهر شريط سفلي وأعلى مقطوعان؛ `route()` لم يكن يعيد التمرير؛ وقسم Deployments كان خارج `data-view` فظهر رأسه وزرّه داخل الصفحة المجاورة.
- **Fix:** قواعد واحدة أخيرة داخل نقاط توقف الهاتف تصلح الشبكات والبطاقات والجداول والنوافذ، وsidebar كامل الارتفاع بتمرير واحد (nav) وتذييل ثابت وهوامش `env(safe-area-inset-*)`، وإعادة تمرير علوية عند تغيّر الصفحة فقط، ووضع قسم Deployments في `<section data-view="deploys">` خاص به. الملفات: `app/src/main/assets/dashboard.html`.
- **Status:** Fixed — guarded by `tests/dashboard-syntax.test.cjs` and `tests/mobile-dashboard.test.cjs`; needs one on-phone scroll check on iOS Safari and Android Chrome.

### «التطبيق لا يظهر في قائمة تطبيقات الوصول للإشعارات» — صندوق وارد حقيقي
- **Report:** «أصلح صلاحية الإشعارات: التطبيق لا يظهر في قائمة تطبيقات الوصول للإشعارات؛ وأضف صفحات لعرض الإشعارات والرسائل والمكالمات والتحكم بها»، وطلبت «إخفاء كل ما يتعلق بالتطبيق بضغطة».
- **Cause:** لم يكن هناك `NotificationListenerService` مُعلن في المانيفست، وأندرويد لا يدرج التطبيق في «الوصول إلى الإشعارات» بدون خدمة تحمل `BIND_NOTIFICATION_LISTENER_SERVICE`؛ ولم تكن صلاحيات SMS/سجل المكالمات مُعلنة.
- **Fix:** `PhoneFeeds.kt` يضيف `PhoneNotificationService` + قراءة SMS وسجل المكالمات وإرسال رسالة وطلب إذن، ومسارات `/api/inbox*`، وصفحة `#inbox` بثلاثة تبويبات (إشعارات/رسائل/مكالمات) مع مسح الكل وفتح التطبيق والرد والاتصال. إخفاء التطبيق: نقل أيقونة التشغيل إلى `activity-alias` وإتاحة تعطيلها/إرجاعها عبر `/api/phone/hidden`. القيد الصادق: إشعار الخدمة الأمامية الإلزامي لا يمكن إزالته قانونيًا.
- **Status:** Fixed — needs device check: بعد التثبيت افتح «الوصول إلى الإشعارات» وتأكد من ظهور Phone Server، ثم أرسل رسالة/مكالمة وشاهدها في Inbox، وجرّب إخفاء الأيقونة وإرجاعها.

### «جدار الحماية: سياسات وتنبيهات لحظية وجدول اتصالات حالية» — جدول حقيقي من النواة
- **Report:** «أعد تصميم Firewall: سياسات وتقسيمات وتنبيهات لحظية، قطع/سماح/مراقبة اتصال، سجل وجدول اتصالات حالية».
- **Cause:** الصفحة كانت تعرض قواعد وسماح/منع ومحاكاة فقط، بلا أي عرض للاتصالات الفعلية.
- **Fix:** `ConnectionTable.kt` يقرأ `/proc/net/{tcp,tcp6,udp,udp6}` ويحوّل عناوين IPv4/IPv6 ويسمّي الحالات ويحوّل uid إلى اسم التطبيق، ويعرضه `GET /api/firewall/connections`؛ وأضيفت للصفحة بطاقة «Live connections» بعدّادات ومفتاح Refresh وزر Block يضيف قاعدة منع. القيد: تطبيق غير root لا يستطيع إسقاط مقبس تطبيق آخر، فالزر يضيف قاعدة لا يقطع الجلسة القائمة.
- **Status:** Fixed — guarded by `tests/firewall.test.cjs` and dashboard syntax tests; needs one on-phone check that the table lists real sockets.

### «أظهر مجلدات /mnt لذاكرة الهاتف داخل Files/OpenCode»
- **Report:** «أظهر مجلدات `/mnt` لذاكرة الهاتف داخل Files/OpenCode».
- **Cause:** `FileBrowser.roots()` كان يعرض جذور التطبيقات و`home` والمجلدات الصريحة فقط، ولا يعرض `/mnt`.
- **Fix:** أضيف جذر `mnt` («System: /mnt») عند قابلية القراءة، فلا يظهر إن منعه أندرويد. الملف: `app/src/main/java/dev/phoneserver/FileBrowser.kt`.
- **Status:** Fixed — needs device check; Android hides most of `/mnt` from an app, so only readable mounts will appear.

### بقية طلبات 1.0.40 — خطة صريحة للنسخة التالية
- **Report:** طلبات كبيرة: Wi-Fi repeater، Phone Control/ADB، IPCam، مكالمات MirrorCast جماعية، إعادة بناء Cluster وDesktop وAI وMCP وUpdates/Settings وDock، تحديث Alpine، وعقد Linux/Windows.
- **Cause:** كل واحدة منها ميزة مستقلة تحتاج تصميمًا واختبارًا على جهاز؛ تنفيذها جزئيًا في هذه النسخة كان سيُنشر وعودًا غير مكتملة.
- **Fix:** سُجّلت كلها بحالة `[ ]` أو `[~]` في `docs/ROADMAP.md` تحت قسم 1.0.40، مع ما نُفّذ فعلًا وما تبقّى. لم يُدّعَ إنجاز أي منها.
- **Status:** Open — planned for 1.0.41+.

## 1.0.39 — 12 December 2026
### «نفذ ما في roadmap في النسخة القادمة» — بث الشاشة والصوت، لقطة شاشة بإعدادات، تحكم ADB/الصلاحيات، الكلاستر على dock/dashboard
- **Report:** «نفذ ما تراه مناسباً في النسخة القادمة، المهم تنفيذ جميع ما في roadmap في النسخة القادمة»، مع طلبات مباشرة: بث الشاشة والصوت، لقطة شاشة بإعدادات، تحكم ADB والصلاحيات، وعرض حالة الكلاستر على الـ dock والـ dashboard.
- **Cause:** لم يكن هناك بث شاشة/صوت في الداشبورد، لقطة الشاشة كانت فقط عبر Shizuku→ملف، قائمة الصلاحيات ناقصة (WRITE_SETTINGS, All files, Full-screen, DND)، وحالة الكلاستر على الـ dock موجودة لكن بدون بث حي.
- **Fix:** New MirrorCast: `MirrorService` (MediaProjection + ImageReader to JPEG + AudioRecord to PCM), `MirrorConsentActivity` for Android's per-session consent, `MirrorCore`/`MirrorCoreTest` for tier/path/token rules, endpoints `/api/mirror*` (status/start/stop/settings/frame/audio/ping/shot), a full dashboard page (canvas + Web Audio, measured fps/KB/s/RTT, mute) and MCP tools. Screenshot with settings: `PhoneControl.captureScreenshot` (raw `screencap` bytes via root or Shizuku, else the newest MirrorCast frame) with saved size/format/quality. Permissions: the manifest now declares WRITE_SETTINGS, MANAGE_EXTERNAL_STORAGE, SYSTEM_ALERT_WINDOW, SCHEDULE_EXACT_ALARM, ACCESS_NOTIFICATION_POLICY, MANAGE_MEDIA and FOREGROUND_SERVICE_MEDIA_PROJECTION, and the Permissions page shows each one's real state plus a button that opens the exact system screen. Cluster: the dock tile and cluster page already show real heartbeat/RTT/leader data, and MirrorCast now exposes the path each stream takes. Security: `localRequest` no longer trusts loopback (the in-app WebView uses the ps_session cookie), CI runs tools/secret-scan.mjs, and the Build workflow also triggers on my-main.
- **Status:** Fixed — needs device check: on a real phone, start MirrorCast over LAN and Tailscale, allow the consent, check frames/audio, take a screenshot, grant the new special permissions from the page, and confirm loopback without a cookie returns 401 while the in-app dashboard still opens. WebRTC/HLS, the desktop receiver, standalone audio-only sessions and on-device acceptance stay in the roadmap as 1.0.40+.

### Loopback bypassed the dashboard password
- **Report:** security review: `GET /api/status` on `127.0.0.1` returned 200 with no credentials.
- **Cause:** `Dashboard.localRequest/sessionValid/authorized` trusted any loopback socket, so any app on the phone (or a tunnel ingress pointed at 127.0.0.1) could read the API.
- **Fix:** loopback trust removed; the in-app dashboard logs in with the `ps_session` cookie issued by `Dashboard.sessionForPhone` before the WebView loads; MCP tool calls run in-process and never needed loopback auth.
- **Status:** Fixed — verified by build + dashboard auth tests; needs one on-phone check that the in-app panel still opens without a password and a plain browser on 127.0.0.1 gets 401.

### Keep CI free of real secrets
- **Report:** 12 December manual scan found no real secrets, only fixtures; keep it that way automatically.
- **Cause:** no CI job scanned for credentials.
- **Fix:** `tools/secret-scan.mjs` in the Build workflow fails on GitHub tokens/PATs, AWS keys, Slack tokens, `ps_…` MCP tokens and long PEM private keys in the source tree; public fixtures/docs are excluded by the script.
- **Status:** Fixed — verified locally (`node tools/secret-scan.mjs` clean) and in CI on this release's build.

## 1.0.38 — 12 December 2026

### AdGuard must keep protecting after a module update
- **Report:** «اضمن استمرار عمل AdGuard بعد التحديث» — an update of AdGuard (or of the modules) restarted the server and left protection off, filters empty or the guest DNS port unbound.
- **Cause:** `ACTION_UPDATE` stopped the server, upgraded Alpine packages and reinstalled AdGuard over its data without saving the settings first, and the supervisor brought the service back without checking what AdGuard actually answered; a `DEGRADED`/`FAILED` daemon stayed broken until the user opened Settings.
- **Fix:** `ServerService` now writes `Backup.snapshotSettings` before any single-module or bulk update, `Backup` reads/writes AdGuard data at `alpine/var/lib/adguardhome`, and the watchdog restarts AdGuard when its daemon reports `FAILED` (`startNow()`) or `DEGRADED` (`restart()`) with a cooldown (`AdGuardWatchdogCore.restartDue`, `Config.adguardWatchdogLastRestart`); `STOPPED` is never touched. `AdGuardWatchdogCoreTest` guards the restart policy.
- **Status:** Fixed — needs device check: update the AdGuard module (and one other module) on the phone, then confirm the log shows the pre-update snapshot and the watchdog report is OK with protection on.

### The rename must be radical: no `homedroid` left except documented read-fallbacks
- **Report:** «هل تعلم اني طلبت تغيير جذري لكلمة homedroid الى phoneserver لا تنسى هذا».
- **Cause:** the earlier sweep renamed headers, the cookie, themes, the token prefix and the mDNS type, but left the default Mosquitto/MinIO users, the `/var/lib/homedroid-*` and `/mnt/homedroid` folders, native-patch identifiers and dev-script temp paths under the old name.
- **Fix:** `apps.json` now uses `phoneserver` for the Mosquitto and MinIO users (a repair adds the `phoneserver` Mosquitto account to an existing password file, and MinIO reads its root user from the environment on every start, so existing data keeps working); `MigrationsCore` moves `/var/lib/homedroid-*`, `/usr/local/bin/homedroid-*` and `/usr/local/lib/homedroid`; `Alpine.LEGACY_LINKS` keeps `/mnt/homedroid` and `/usr/local/lib/homedroid` as symlinks for old sessions; the Tailscale patch helper is `phoneServerClientLoopback`; dev scripts use `phoneserver` paths, the `phoneserver` AVD and `ps-dark`/`ps-light`. The complete list of what stays read-compatible is [`docs/BRANDING.md`](../BRANDING.md), and the roadmap has the 1.1 removal item.
- **Status:** Fixed — needs device check: update over 1.0.37, start the server, confirm module data moved, an old `/mnt/homedroid` command still works, and the Mosquitto connection details show `phoneserver`.

### Alpine 3.24 is the shipped branch; 3.24.4 and 3.25.0 are out
- **Report:** «هل يعمل بـ Alpine أي نسخة و هل يوجد لها تحديث».
- **Cause:** `Alpine.kt` pinned `BRANCH = 3.24` and `VERSION = 3.24.2`, so fresh installs unpacked the
  3.24.2 minirootfs even though 3.24.4 is the newest point release on that branch and Alpine 3.25.0
  is the current stable. Installed phones never received a rootfs image update; `apk upgrade` only
  refreshes packages inside their branch.
- **Fix:** fresh installs now unpack the signed `alpine-minirootfs-3.24.4` (same branch, same
  repositories, sha256 still verified); existing installs keep their rootfs and get the same package
  fixes through `apk upgrade`. The 3.25 move is an opt-in, backed-up branch upgrade tracked in
  `docs/ROADMAP.md` with its acceptance checks, because it rewrites `etc/apk/repositories` and
  restarts every module and must be tested on a phone first.
- **Status:** Fixed — needs device check: install on a clean phone and confirm `cat /etc/alpine-release`
  reports 3.24.4.

## 1.0.37 — 12 December 2026

### «nothing is blocked» although AdGuard Home runs — the permanent fix lives in Phone Server
- **Report:** «AdGuard يعمل لكنNothing is blocked» — queries from tailnet devices were not filtered even with protection on and blocklists loaded.
- **Cause:** per-client entries in AdGuard's `clients` list were created with `use_global_settings:false` and `filtering_enabled:false`, so tailnet clients arriving through the patched port map as `127.a.b.c` matched `NotFilteredNotFound` while `127.0.0.1` was blocked.
- **Fix:** `AdGuardClients` now adds clients with global settings and repairs existing ones through `/control/clients/update`; a new reconciler (`AdGuardWatchdog`, every 60 s, cooldown-guarded, `AdGuardWatchdogCore` + tests) re-enables protection, refreshes empty blocklists, restores per-client global settings, re-applies encrypted DNS and removes a restrictive `bind_hosts` — via AdGuard's HTTP API and config file (with `.ps-backup`), so an AdGuard update, reinstall or web-UI change is repaired automatically. Surface: `/api/adguard/watchdog`, MCP `adguard_watchdog`, AdGuard daemon TCP health check. The AdGuard default config no longer writes `bind_hosts`.
- **Status:** Fixed — verified on the phone: protection on, 64 filters / 4,871,782 rules, 6/6 clients global, `dig -b 127.72.53.126 @127.0.0.1 -p 1053 doubleclick.net` → `0.0.0.0` with query-log reason `FilteredBlackList`, `example.com` resolves, DoH/DoT listening. Watchdog UI line on the AdGuard card still to add.

### Modules page, system folders for OpenCode, smart cleanup, and the homedroid rename
- **Report:** «أعد تصميم صفحة Modules من الصفر… OpenCode reaches system folders… cleanup of app memory… rename homedroid to phoneserver…» (12 December 2026).
- **Cause:** features requested, not bugs.
- **Fix:** Modules groups by priority (Needs attention → Running → Updates → Stopped & off → Not installed, `mod.group.*` i18n); explicit allow-listed system roots for OpenCode (`/api/developer/roots`, Alpine binds, `sys-*` file-browser/MCP locations, `AgentRootsCore` guards); smart cleanup scan/apply (`/api/maintenance/cleanup`, MCP `cleanup`, Files page card) that only ever touches Phone Server's own leftovers; homedroid→phoneserver rename of paths, aliases (legacy fallback), salt, headers, channel, with `Migrations` renaming persisted dirs at start and mosquitto/minio usernames deliberately kept.
- **Status:** Fixed — needs device check: module data surviving the rename (start the server, confirm a module's data dir moved and the app runs), and the watchdog repair after an AdGuard update on a real phone.

### Report: «هناك خلل حصل على الحساب و التنبيهات»
- **Report:** «هناك خلل حصل ت sapplies على الحساب و التنبيهات» (12 December 2026) — a glitch on the Account and Notifications pages.
- **Cause:** not reproduced yet: on the phone `GET /api/settings` and `GET /api/notify` both answer 200 with sane data and the Telegram channel delivers (history shows `sent`); no job is failing now.
- **Fix:** none yet — needs the exact symptom (which page, what happened). Meanwhile the redesigned Modules page surfaces any failed module under «Needs attention» at the top.
- **Status:** Open — reproduce with the reporter, then fix and verify on the phone.

### OpenCode must move to V2 and keep receiving updates
- **Report:** «إكمال المهمة الأساسية أولاً (OpenCode V2 → push → release)».
- **Cause:** the module still installed and checked the legacy `opencode-ai` V1 package and started the server with the V1 password variable.
- **Fix:** the catalogue now installs `@opencode/cli` and its architecture-specific musl packages, runs with `OPENCODE_PASSWORD`, preserves `/var/lib/opencode/password` and `/opt/opencode/version`, and checks `@opencode/cli` for future updates. `AppsTest` and `AppUpdatesCoreTest` guard the package and update path.
- **Status:** Fixed — needs device check: install or update OpenCode on the phone, sign in with the existing Connection details password, and run a later npm update check.

### OmniRoute needs an explicit routing mode
- **Report:** «كلا الخيارين: Toggle في الإعدادات» — provide the routing-mode toggle in Settings.
- **Cause:** OmniRoute was only another provider in the manual chain; there was no way to make it replace the chain or run before it.
- **Fix:** added MANUAL, OMNIROUTE_ONLY and OMNIROUTE_FIRST to the AI backend and dashboard, including EN/AR/PT-BR copy. Only hides the manual controls and never silently falls back to them; First puts OmniRoute before the requested model and chain. Provider prefixes are preserved correctly, and the saved radio state is restored. `AiUsageCoreTest` and `tests/omniroute-routing.test.cjs` guard the behaviour.
- **Status:** Fixed — needs device check: exercise all three modes on the phone with a connected OmniRoute provider.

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
- **Fix:** pending — capture AdGuard's 400 message for the exact body the app sends and correct the payload (see the earlier "named clients stayed empty" entry).
- **Status:** Open — needs the phone.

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
