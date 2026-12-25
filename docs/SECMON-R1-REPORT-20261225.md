# SECMON-R1 periodic report — 25 December 2026

Request: `REQ-20261223-079` («إضافة مهمة مراقبة و تحليل وجود ثغرات امنية و معالجتها»).
Register: `docs/SECMON-R1-BASELINE.md` · baseline tool: `tools/secmon-baseline.mjs`.

## Arabic summary — الملخص بالعربية

- الحالة: خط الأساس مكتمل ومُعاد إنتاجه؛ **لا أسرار حقيقية** في الملفات المتتبَّعة (0 مطابقة)،
  بوابات CI مثبتة (gitleaks v8.24.2 + 48 مرجع Action مثبّت بـ SHA + خطوة SECMON baseline جديدة).
- New: 1 · Fixed: 0 · Open: 5 — لا توجد ثغرات Critical/High مفتوحة؛ النتائج المفتوحة منخفضة
  (SEC-001, SEC-002, SEC-003, SEC-006) ومتوسطة واحدة (SEC-004: لا يوجد مسح استشارات حزم محلياً).
- ما يحتاج قرار المالك: هل تبقى حركة HTTP المحلية كما هي (SEC-001) أم نقيّدها بإعداد شبكة محلي؟
  وهل نضيف مسح استشارات أمنية للحزم في CI (SEC-004)؟
- حدود صريحة: لا ثنائي gitleaks محلي (CI هو الحكم)، ومسح قاعدة الاستشارات الأمنية
  NOT RUN locally.

## Status

- New: 1 · Fixed: 0 · Open: 5 · Verified: 2 (SEC-005 secrets gate, SEC-007 CI pinning).
- Register entries: SEC-001 Low TRIAGED, SEC-002 Low TRIAGED, SEC-003 Low TRIAGED,
  SEC-004 Medium NEW/TRIAGED (advisory scan NOT RUN locally), SEC-005 Low VERIFIED,
  SEC-006 Info TRIAGED, SEC-007 Info VERIFIED.
- No Critical or High finding is open; no `ACCEPTED_RISK` was claimed (needs owner approval).

## CI guard added

- `.github/workflows/build.yml` checks job now runs `node tools/secmon-baseline.mjs --json`
  after the node test suite; a high-confidence secret hit exits non-zero and the JSON lands in
  the existing failure-log artifact. Pinned gitleaks job stays authoritative for secrets.
- `tests/secmon-baseline.test.cjs` pins both the workflow step and this report.

## Decisions needed from the owner

1. SEC-001: keep `usesCleartextTraffic="true"` for local LAN/tailnet (documented risk) or
   restrict via a local-only network security config in a later slice.
2. SEC-004: approve adding a free package-advisory scan (and Gradle verification metadata)
   to CI; no paid scanner is proposed.

## Next review

Re-run the baseline tool and update this report after the next security-relevant slice or
before the next release; rotate any real secret through the owner vault process if a future
scan reports one (never paste secret values into docs or chat).
