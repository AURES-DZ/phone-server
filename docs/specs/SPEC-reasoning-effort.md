# SPEC — Reasoning Effort multi-level control (Phone Server)

**Status:** DESIGN ONLY — implementation scheduled **v1.3.1** (ships together with O-020 MCP OAuth per OWNER-DEC-20270101-004)
**Requested:** 2027-01-01 · owner order **O-022 / REQ-20270101-014** (P1, owner_chat)
**Owner intent:** Upgrade the current boolean `thinking` toggle (bottom bar `thinking / Qwen4 35B-A3B` + collapsible `التفكير ..` panel) into a full multi-level Reasoning Effort control (`off/low/medium/high/max`) with a provider capability mapper, per-session/agent persistence, quota-aware fallback, and orchestration defaults — without breaking streaming, tool calling, or any existing function.
**Dependency:** partially satisfies **REQ-20261231-009** (reasoning level selector).
**Implementation note (queued, no code now):** pure `ReasoningEffortCore.kt` (level enum, boolean migration true→high/false→off, provider capability map with graceful degradation, token-budget conversion, quota-aware auto-fallback) + `ReasoningEffortCoreTest.kt` JVM tests (migration, full-level provider, on/off-only provider, no-thinking provider) — same *Core.kt + JVM test pattern as W1–W7.
**Cross-links:** `docs/ROADMAP.md` (v1.3.1 candidates), `docs/V1.3-LEDGER.md` (v1.3.1 candidate list).

---

## Owner directive (verbatim)

المهمة: إضافة دعم كامل ومهيكل لميزة Reasoning Effort (مستويات التفكير) في تطبيق Phone Server (dev.phoneserver)، مع ترقية خيار thinking الحالي إلى تحكم متعدد المستويات يعمل بأمان عبر النماذج والوكلاء دون كسر أي وظيفة قائمة.

1. الفحص الأولي قبل أي تعديل:
- افحص بنية المشروع الحالية لتحديد مكان تخزين وإرسال إعداد `thinking` الذي يظهر حالياً في الشريط السفلي (`thinking / Qwen4 35B-A3B`) ومكوّن عرض سلسلة التفكير القابل للطي (`التفكير ..`).
- حدّد مسار الطلبات الفعلي: هل يستدعي التطبيق واجهات النماذج مباشرة أم يمر عبر وكيل/خلفية مثل OpenCode أو خوادم MCP؟ وما الحقول التي يدعمها كل مزود مهيأ في المشروع حالياً (مثل مزودات OpenAI-compatible، OpenRouter، NVIDIA NIM، Anthropic، Gemini، أو الخوادم المحلية).
- لا تفترض أسماء معاملات غير مدعومة؛ تحقق من عقود API المستخدمة فعلياً داخل الكود قبل بناء طبقة المواءمة.

2. نموذج البيانات والحفظ:
- أنشئ نوعاً موحداً `ReasoningEffort` بالقيم: `off`، `low`، `medium`، `high`، `max` (مع قيمة افتراضية تحترم سلوك النموذج الأساسي عند عدم التحديد).
- حافظ على التوافق الخلفي مع أي حالة `thinking` منطقية (Boolean) محفوظة سابقاً عبر ترحيلها تلقائياً (مثلاً `true` إلى `high` أو الافتراضي المناسب، و`false` إلى `off`).
- احفظ الإعداد على مستوى الجلسة والوكيل (`Brain` / `Chief Orchestrator`، `Plan`، `Build`، `Body`) مع خيار قيمة افتراضية عامة، بحيث يبقى محفوظاً بعد إعادة تشغيل التطبيق.

3. طبقة مواءمة المزودين والقدرات (Provider Capability Mapper):
- صمّم محوّلاً منفصلاً يحوّل قيمة `ReasoningEffort` الموحدة إلى المعامل الفعلي الذي يدعمه كل مزود ونموذج، وتجنّب إرسال أي حقل غير مدعوم لمنع أخطاء `400 Bad Request`:
  - المزودات التي تدعم معامل الجهد (`reasoning_effort` أو `reasoning` بمستويات نصية) تُمرّر المستوى المطابق مباشرة.
  - المزودات التي تعتمد ميزانية رموز تفكير (Token Budget) تُحوّل كل مستوى إلى سقف رموز قابل للضبط عبر الإعدادات (وتعطّل التفكير عند `off`).
  - نماذج الأوزان المفتوحة والمنصات المشابهة (مثل `Qwen4 35B-A3B`) يُربط فيها `off` بتعطيل وضع التفكير إن كان المزود يدعم ذلك، مع ضبط سقف الرموز/المعامل المكافئ لبقية المستويات.
  - إن كان النموذج لا يدعم التفكير المتدرج (بل تشغيل/إيقاف فقط أو لا يدعم التحكم بالتفكير أصلاً)، اعرض المستويات المدعومة فعلياً فقط (Graceful Degradation) دون إرباك المستخدم أو كسر البث المباشر (Streaming) أو استدعاء الأدوات (Tool Calling).

4. تحديث واجهة المستخدم (بما يتطابق مع تصميم التطبيق الحالي):
- حوّل العنصر النصي `thinking` بجانب اسم النموذج في الشريط السفلي إلى زر تفاعلي يعرض المستوى النشط بوضوح (مثل `تفكير: منخفض` / `مرتفع` / `أقصى` / `بدون تفكير` أو شارات مختصرة `off` / `low` / `medium` / `high` / `max` بما يلائم المساحة المتاحة على شاشة الهاتف).
- عند النقر عليه، افتح قائمة سفلية (Bottom Sheet) تعرض فقط المستويات التي يدعمها النموذج النشط حالياً، مع وصف عربي مختصر يوضح أثر كل مستوى على السرعة والعمق واستهلاك الرموز.
- اسمح بتغيير المستوى في منتصف الجلسة دون مسح المحادثة أو مقاطعة العمليات الجارية، على أن يُطبق التغيير بدءاً من الطلب التالي.
- طوّر صندوق `التفكير ..` القابل للطي لإخفائه تلقائياً عند `off` أو عند عدم وجود محتوى تفكير، واعرض عداد رموز التفكير بجانب عنوانه متى أعادها المزود في الاستجابة.

5. إدارة استهلاك الرموز والحصص (لمنع تكرار حالة الحظر):
- اربط ميزة `ReasoningEffort` بعدّاد الاستهلاك الحالي في شريط الحالة (الذي يعرض استهلاك الرموز وحالة `محظور`).
- احسب رموز التفكير بدقة ضمن إجمالي استهلاك الجلسة والحد الأقصى اليومي/الدوري إن كان المزود يبلّغ عنها.
- أضف تنبيهاً خفيفاً أو خيار خفض تلقائي للمستوى (Fallback) إلى `low` أو `off` عند اقتراب الاستهلاك من الحد المسموح أو عند اختيار `max` وجلسة العمل في وضع محدود الميزانية.

6. التكامل مع التنسيق بين الوكلاء (Orchestration):
- اجعل وكيل الإشراف `Chief Orchestrator` (`Brain`) يستخدم افتراضياً مستوى أخف (`low`) في عمليات المتابعة الدورية واستعلامات الحالة الموجهة إلى `Body` (مثل `ask_body_to_do`)، دون إجبارها على `high` أو `max` إلا عند التحليل المعقد أو وجود تعارض.
- تأكد من تمرير معامل `ReasoningEffort` بأمان عبر طبقة التوجيه/المتغيرات (variants) إن كان التطبيق يفوّض التنفيذ لوكيل خلفي.

7. الاختبار والتوثيق:
- أضف اختبارات وحدة لطبقة تحويل `ReasoningEffort` تغطي: الترحيل من الإعداد القديم، النماذج التي تدعم جميع المستويات، النماذج التي تدعم التشغيل/الإيقاف فقط، والنماذج التي لا تدعم التفكير.
- تحقّق من سلامة البناء (Build) وعدم تأثر البث أو استدعاء أدوات MCP.
- بعد الانتهاء، اعرض ملخصاً واضحاً يتضمن: الملفات التي عُدّلت، جدولاً يربط كل مزود/نموذج في المشروع بالمستويات الفعلية المدعومة والمعامل المرسل إليه، وأي قيود حالية في المزودات لا تتيح التمييز بين `low` و`medium` و`high` و`max`.
