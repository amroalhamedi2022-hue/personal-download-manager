# Legacy master requirements cross-reference — 2026-12-10

All 81 F identifiers from the repository master plan are retained below, verbatim.
The original checkbox is historical source status, not a new Android acceptance assertion.
Each group has a current Android evidence boundary; consult HYPERGET_OWNER_REQUEST_AUDIT_2026-12-10.md.
No requirement is removed or closed by this cross-reference. Full original P/N/T and screenshot-control
reverification remains open; issue #70 separately retains all Continuity criteria.

## F00

Open full source and historical evidence reconciliation; preserve previous Windows register.

- [x] **F00-01** — تثبيت اسم **HyperGet** والنطاق Windows أولًا، فصل الوظائف PR #3 عن الثيمات PR #4، والمصدر `main` (دليل كود/وثائق حتى 2026-11-03؛ لا يعني جميع الملفات متطابقة).
- [ ] **F00-02** — إعادة جرد حيّ للمتطلبات `P0–P8 + N01–N26 + T01–T20 + A/R/C + طلبات المحادثات` على أحدث `main` وPR #3، ومعالجة تناقضات الوثائق؛ تقرير diff: `in main / only PR3 / only PR4 / missing / blocked`.
- [ ] **F00-03** — **تم استلام واستخراج أرشيف المقارنة يوم 2026-11-03 (26 صورة فعلية: 15 IDM و11 HyperGet)**، وتم إنشاء فهرس وظيفي لكل صورة في `docs/roadmaps/HYPERGET_IDM_26_SCREENSHOT_FUNCTIONAL_AUDIT_2026-11-03.md`؛ **مفتوح** حتى مطابقة كل control بالكود الحالي وباختبار Windows مثبت. رقم «27» تاريخي ولم توجد الصورة الإضافية داخل ZIP، ولا نفترض وجودها.
- [ ] **F00-04** — خطة cherry-pick/patch لكل وظيفة نجحت في PR #3 إلى main، مع تحقّق الاختبارات على main دون نقل تعديلات الثيمات، وتوثيق تعارضات dependency.
- [ ] **F00-05** — جرد مكتبات/تبعيات/توقيعات/المصدر/الـGPL/APK غير المعني؛ عدم نقل أسرار أو تغيير DB/IDs أو فقدان توافق الإضافة القديمة.

## F01

Partial Android evidence: real HTTP, resume and hash; full requirement remains open.

- [x] **F01-01** — وجود اختبار HTTP/HTTPS Range الحقيقي والبصمة والـETag والحجم/الـ206/416، على فرع الوظائف؛ أدلة `41644175005`, `41644174993`، والقيمة الأصلية `P2-01/02` (قبول تكامل محدد لا إغلاق كل حالات المستخدم).
- [ ] **F01-02** — إغلاق الـ16 simultaneous *active* transfers ومقارنة 1/4/16 × 3 جولات × SHA دون تدهور >15% throughput أو >15% memory، مع CPU/IO؛ تحليل 60/56/48/تقلب CI والسبب الجذري. أحدث fail `41644174970`.
- [ ] **F01-03** — pause/resume/stop/stop-all/cancel/reset/delete record/delete partial/delete completed؛ عدم حذف مكتمل دون إذن، عدم مسح مصدر، وإظهار الفرق بين إزالة السجل والملف، مع undo حيث يغطي النطاق.
- [ ] **F01-04** — الذرّية في lifecycle مع كل السباقات: start/pause/cancel/delete/update URL/edit path/queue refill/app shutdown، no late write/no orphan sockets/no resurrection.
- [ ] **F01-05** — crash/kill/restart/recover مع journal وflush وذرية publish (HTTP/FTP/HLS/aria2)؛ فشل disk write/low space/identity swap/symlink/concurrent name دون تلف ولا إعلان نجاح كاذب.
- [ ] **F01-06** — retry budgets مؤرشفة، backoff/429/503/Retry-After/timeout/read/socket reset وhost-specific limits؛ التعامل مع نفاد كل المحاولات/تبديل الشبكة/اتصال محدود.
- [ ] **F01-07** — file identity: ETag/Last-Modified/length/HTTP 200 بدل 206، FTP SIZE/MDTM، تغير روابط أو HLS playlist وmirror؛ رفض خلط ملفات مختلفة؛ explicit restart من الصفر مع موافقة.
- [ ] **F01-08** — unknown/zero/huge/>4GiB/Unicode/RTL/long Windows paths/duplicates/permissions/sparse/readonly/unplugged disk؛ ETA غير معروف عند الجهل، وno-overwrite.
- [ ] **F01-09** — limits global/host/queue/file/part/speed + connection counters وتخزين الإعداد الفعّال وsource of effective value؛ fairness وعدم starvation وتغيير الإعداد أثناء النقل.
- [ ] **F01-10** — بيانات المهام/التصنيفات والطوابير وسجلات الخطأ والتاريخ والعلاقات بعد restart أو update، migration متوافق للخلف وrollback/backup من بيانات اختبار.
- [ ] **F01-11** — checksum SHA-256/MD5 عند الطلب (MD5 للتحقق العادي لا الأمان)، طول/حجم/المصدر والتقدّم، وعدم اعتبار تنزيل مكتمل إلا بعد تحقق ونشر نهائي.

## F02

Partial Android evidence: FTP 5/5 and HLS fixture; other protocols and Windows integration open.

- [x] **F02-01** — FTP auth/anonymous/REST resume وWinCred واختبار loopback مثبت على فرع الوظائف، `41644175031`, `41644174967`; **لا يعني مدمجًا في main**.
- [x] **F02-02** — HLS redirect/manifest/segments/assembly+SHA وقيود same-origin/headers مثبتة في Windows `41644175399` على فرع الوظائف.
- [x] **F02-03** — aria2 adapter اختياري وRPC lifecycle تجريبي مع Windows test `41644174869`, `41644174895`؛ **ليس افتراضيًا، ولا معتمدًا لعموم الوظائف**.
- [ ] **F02-04** — تفعيل FTP من main وتأكيد UTF-8/Unicode/مسافات/منفذ/Passive/530/550/Server disconnect/REST unsupported/size mismatch؛ اختبار GUI + Installer + LAN إذا توفر، clean restart.
- [ ] **F02-05** — HLS master/media playlists، تغيّر التسلسل/segment URLs، auth وredirect، restart/pause، ملفات مفردة/مجمّعة؛ إنجاز اختبارات end-to-end ملف قابل للتشغيل وحفظ المصادر عند الفشل.
- [ ] **F02-06** — قرار aria2 النهائي: مقارنة **نفس ملفات/نفس بيئة** مع المحرك الحالي، 16 مهمة، headers/cookies/proxy/resume/cancel/path/metadata/loopback + WinCred/installer وGPL؛ إما اعتماد موثق دون فقد قدرات أو إبقاؤه opt-in، ولا تبديل صامت.
- [ ] **F02-07** — توثيق ودعم ما اعتمده المستخدم من أنواع التنزيل الإضافية؛ DASH في F08، ومراجعة SFTP/FTPS/MMS/legacy/dial-up كقرارات مطابقة منفصلة لا اختزالها في FTP. BitTorrent كان له قرار إلغاء تاريخي؛ **لا يُفعّل افتراضيًا**، ويُسجّل أي اختلاف لاحق قبل التنفيذ.

## F03

Android screens exist; per-control / Windows acceptance not complete.

- [ ] **F03-01** — Toolbar: `Add URL`, `Resume/Start`, `Stop`, `Stop All`, `Delete`, `Delete Completed`, `Options`, `Scheduler`, `Start Queue`, `Stop Queue`, `Grabber`, `Refresh Address` إن كان معتمدًا؛ كل زر متصل بفعل حي وتتغير صلاحيته بوضوح. **تحديث 2026-11-05 (PARTIAL/CODED):** إضافة `Add URL` و`Delete Completed` إلى toolbar مع نفس handlers الحالية وحالة enable/disable مرتبطة بالحالة الفعلية.
- [ ] **F03-02** — القوائم العلوية `Tasks / Downloads / View / Help` وفروعها والـsubmenus، نفس الأوامر مع Toolbar بلا اختلاف في النتائج؛ copy URL/details/open file/open folder/properties/move/queue/category. **تحديث 2026-11-05 (PARTIAL/CODED):** توسيع Tasks menu بأوامر Scheduler/Queues/Stop All/Delete Completed/Speed Limiter/Options باستخدام نفس الأفعال المشتركة بدون نسخ handlers.
- [ ] **F03-03** — Right-click على ملف، مجموعة ملفات، فراغ القائمة، Category، Queue، System Tray، وصف الأوامر وعملها على multi-selection.
- [ ] **F03-04** — shortcuts حقيقية: `Ctrl+F` search، `Ctrl+C/V` نص داخل search، `Escape` مسح، `Ctrl+Shift+O` open folder، `Enter`, `Delete`, multi-select, focus/tab order، وحرّك الأفعال الأخرى وفق جدول مقارنة IDM.
- [ ] **F03-05** — شجرة Categories/Queues: add/edit/delete/move/merge، counts، default directory/file types/site rules، Filters `All/Unfinished/Finished/Queues` مع الحالة الصحيحة والبحث المركب.
- [ ] **F03-06** — جدول التنزيلات: Name/Size/Status/Remaining/Speed/Last Try Added/Description/URL/Category/Queue/Progress؛ sort stable، resizing، reorder، hide/show، exact pixels/defaults، horizontal scroll، selection 1k/10k، persist across reboot.
- [ ] **F03-07** — status bar: عدد الملفات والمحدد والمكتمل/النشط والسرعة/الحجم عند إمكانية الحساب، دون كذب في unknown؛ Menu/Toolbar/Status bar إظهار/إخفاء إن كان له إعداد وظيفي.
- [ ] **F03-08** — نافذة Add URL/Batch: clipboard, URL, headers/login, start now/later/queue/category/description/filename/directory/test address/errors؛ منع duplicate وحالات URL malformed.
- [ ] **F03-09** — نافذة Properties/Edit: URL/source, credentials ref, size/ETag/status, description/category/directory, refresh address، تغيير أثناء التنزيل بأمان.
- [ ] **F03-10** — نافذة Progress: `Info / Speed / On Completion / Connections (parts)` كما في المرجع، ذات بيانات فعلية؛ pause/resume/cancel/open folder/graph hide-show؛ حفظ Speed وOn Completion بعد **إغلاق التطبيق وإعادة فتحه**؛ عدم الخلط بين نسبة الملف وصفوف الأجزاء.
- [ ] **F03-11** — Download Complete dialog وسلوك فتح الملف/المجلد/الإغلاق/عدم الإظهار، حسب الخيارات؛ no auto-run غير مأذون، لا مطالبة كاذبة بالنجاح.
- [ ] **F03-12** — Tray actions: open/minimize/close-to-tray/exit, pause/start/stop queues, speed preset, options, updates, notification count، حفظ سياسة الإغلاق والصوت والبدء التلقائي.
- [ ] **F03-13** — قبول Windows keyboard/RTL/Unicode/long names/DPI 100/125/150/200% **للوصول إلى جميع الأوامر**؛ تعديل محاذاة أو مقاس فقط عند كسر وظيفة، لا تغيير ألوان/ثيمات أو Liquid Glass.
- [ ] **F03-14** — طابِق الصور **P01–P26 من الأرشيف المتاح** بندًا بندًا؛ أظهر الحالة per control مع أحدث main وPR3 ودليل Windows GUI، وابحث عن صورة إضافية فقط إن وجد مصدرها؛ لا إغلاق للمطابقة الكاملة بمجرد استخراج الصور.

## F05

Partial evidence for Edge/HTTP external capture, no blanket browser/site support.

- [x] **F05-01** — real Chrome + Firefox native messaging capture smoke on installed Windows, `41644174813` (على PR #3 فقط).
- [ ] **F05-02** — ضمان Edge أيضًا وإصدار إضافة متوافق مع اسم HyperGet، الاستمرارية بعد upgrade/rollback، وnative host registration لبيانات قديمة.
- [ ] **F05-03** — automatic capture اختياري، Download selected/all، إرسال الصفحة، تصفية الروابط/الامتدادات، video button عند الدعم، اختبارات رفض/تعطّل host/fallback browser.
- [ ] **F05-04** — نقل cookies/headers/referer/authorization فقط للأصل المأذون، origin-bound redirects، permission minimisation، no browser history harvest/leaks.
- [ ] **F05-05** — Refresh Download Address للـ403/expired signed URLs عبر browser/manual/host plugin، فحص الهوية قبل إكمال جزء سابق.
- [ ] **F05-06** — Clipboard URL/batch/text file `.txt/.url` UTF-8/UTF-16، drag/drop أصلي متعدد الملفات، تجاوز المجلد/الملف الضخم/المكرر، وتوثيق Windows GUI drop الحقيقي.
- [ ] **F05-07** — site credentials/cookie expiration/user prompt، إخفاء الأسرار من الأخطاء/diagnostics وexports، مع سيناريوهات تسجيل دخول/خروج مصرح بها.

## F06

Existing queue engine and settings; full scheduler/queue lifecycle and audio hardware acceptance open.

- [x] **F06-01** — Queue + Part I/O lifecycle Windows regression على PR #3 `41644175162` (ضمان نطاق هذا الاختبار فقط).
- [ ] **F06-02** — Create/edit/rename/delete queue، add/remove/move ordering، priority + host fairness، queued paused لا يعاد تشغيله، حدود global/queue/site/part.
- [ ] **F06-03** — Scheduler start/stop/multiple queues, repeated schedules/day-of-week, missed wake events, auto retries, time/traffic quota، واستعادة الجدول بعد restart.
- [ ] **F06-04** — categories automatic path/extension/site rules، custom rule precedence، وعدم ضياع التصنيف/الطابور بعد إعادة فتح البرنامج.
- [ ] **F06-05** — on completion لكل Task/Queue/Batch: notification/sound/open folder/antivirus/script with consent/sleep/shutdown countdown optional (no accidental destructive action).

## F07

Bulk fixture passed; complete persistent package/plugin lifecycle not established.

- [ ] **F07-01** — Link collector يقبل page URL وplain URL/text/clipboard، crawling محدود depth/count/time/domain، cancellation وdedup يحافظ على query/signature.
- [ ] **F07-02** — review table للاسم/المصدر/الحجم/الحالة/عدد الحزم/نوع الرابط/الطريق؛ start later vs queue vs auto-confirm/auto-start per trusted source فقط.
- [ ] **F07-03** — Package Service دائم: id/name/expected part count/source of count/order/index/duplicate/unknown/missing/incomplete/grouped progress + restart.
- [ ] **F07-04** — host availability states: online/offline/uncertain/login/captcha/temporary/blocked، لا اعتبار فشل HEAD دليلًا على الغياب.
- [ ] **F07-05** — plugin API `Crawler/Host/Resolver` مع versioned contract, error types, timeouts, cancellation, network scopes, isolated tests، وتوافق repository data.
- [ ] **F07-06** — trusted plugin import/enable/disable/update/rollback/signature/checksum, settings and account storage، سياسة sandbox للغير موثوق قبل التنفيذ.
- [ ] **F07-07** — local fixture plugin يجلب حزمة أجزاء فيها duplicates/missing/locked links، end-to-end Windows إثبات قبل دعم مواقع حقيقية.

## F08

HLS/MP4 and multipart fixtures passed; remaining advanced media/mirror/archive/captcha/site work open.

- [ ] **F08-01** — supported-sites matrix لمواقع يختارها المستخدم لاحقًا وروابط مصرح بها: crawl/direct/account/rate-limit/captcha/refresh وسبب unsupported؛ لا افتراض قدرات عامة.
- [ ] **F08-02** — Captcha task queue single-active default: user browser challenge, notify, timeout/expire/cancel/retry/skip/background unaffected، لا تخزين حل قديم أو تجاوز حماية المواقع.
- [ ] **F08-03** — mirror selection/rank/failover مع immutable content identity والتحقق من hash/size/validators وعدم خلط بيانات من مصدرين مختلفين.
- [ ] **F08-04** — كشف روابط أجزاء RAR/ZIP/7z missing/duplicate/order مع **confidence** وأسباب؛ ZIP range preview if compatible.
- [ ] **F08-05** — optional extractor ZIP/RAR/7z multipart encrypted/password/user consent؛ no auto execution/delete، disk budget، archive traversal/symlink/bomb/path hazards guard، preserve sources on failure.
- [ ] **F08-06** — HLS quality variant selection، DASH manifest/segments، yt-dlp adapter for supported sites (including YouTube when compatible), playlists, subtitles/audio selection and update policy.
- [ ] **F08-07** — FFmpeg (or vetted equivalent) audio/video remux/merge with progress/cancel/timeout/validation/licensing، never lose source fragments until verified final.
- [ ] **F08-08** — explicit live-stream scope/capture/reconnect/stop/finalise policy، separate from VOD; Site Grabber/site copy wizard مع filters/depth/filetypes/size/request cap/preflight review.

## F09

Android share/import and update components exist; full CLI/backup/updater acceptance open.

- [ ] **F09-01** — CLI complete: add/start/stop/status/list/queue/import/export with safe path/headers and exit codes، لا HTTP API مفتوح بلا مصادقة.
- [ ] **F09-02** — batch URL generators (numeric ranges/wildcards) وpaste multiple + duplicate preview + parsing quote/Unicode؛ أكثر من ملف `.url/.txt` في drop واحدة.
- [ ] **F09-03** — open with/share via Windows/URI/clipboard/tray/drop-target optional؛ لا hijack browser silently.
- [ ] **F09-04** — import/export download list and jobs history/backup/restore، exclude secrets by default and preserve IDs/status/settings.
- [ ] **F09-05** — تحديث البرنامج: check/apply/restart/rollback provenance and known binary hash؛ non-invasive notification خيار المستخدم.

## F10

Android regression evidence is not comparative physical-device or Windows performance acceptance.

- [ ] **F10-01** — gate real Windows HTTP 1/4/16 *active* transfers each 3 paired rounds × 63 SHA; measure throughput, WorkingSet and Private Bytes; no 15% regressions vs fixed baseline. Blocked by `41644174970`.
- [ ] **F10-02** — compare HyperGet vs actual installed IDM: same PC/CPU/network/files/times/sequences ×3 مع process tree، idle/minimised/window open/closed/task1/4/16; لا نسبة RAM «أخف من IDM» دون الدليل.
- [ ] **F10-03** — 1,000/10,000 items startup/search/sort/filter/multi-select/scroll/category counts، latency p50/p95، RAM/CPU/handles budgets.
- [ ] **F10-04** — 50 open/close windows + 30 minute soak + pause/resume/retry/100 cancel loops، no memory/handles growth unexplained and no UI stalls.
- [ ] **F10-05** — security review: cookies/secret redaction, IPC forged/oversized messages, plugin sandbox, SSRF/private address policy, path/symlink, archives, binary provenance/signatures/licences/GPL distribution.
- [ ] **F10-06** — Windows real E2E for DPI, accessibility/keyboard, Arabic+English names/links and system changes *on controls*, Windows 11 + Chrome/Edge/Firefox + clean and upgraded install.

## F11

No signed candidate delivery or merge/main acceptance in this batch.

- [x] **F11-01** — Windows cross-version upgrade/rollback test على فرع الوظائف `41644174974`؛ لا يعد إصدار المستخدم النهائي.
- [ ] **F11-02** — ترقية كل دفعة functional-only ناجحة إلى main بــselective merge/cherry-pick، مراجعة diff والتصادم مع PR #4 والثيمات، CI exact HEAD على main.
- [ ] **F11-03** — package exactly ONE Windows `.exe`, SHA-256, install/uninstall/upgrade/restore/compatibility, preserving files/settings/credentials, no `preview` or experimental identity، signed only if available and truthful.
- [ ] **F11-04** — final coverage report P0–P8/N01–N26/T01–T20 + original P01–P27 screenshot controls عند توفرها، مع `implemented / tested / blocked / explicit user deferred`، بلا مطالب منسية.
- [ ] **F11-05** — user-usable final installer link, version, exact commit, SHA, release notes, known issues and recovery instructions؛ لاحقًا التحديث على التطبيق نفسه وليس إعادة إصدار منفصل بلا ترقية.

## F12

Android active by subsequent owner instruction; physical-device and signed upgrade acceptance open.

- [ ] **F12-01** — احتفظ بـP9-01..05: إذن منفصل لتحديد Android، reuse مشتركة، UI/service/background/battery/browser media، واختبارات restart/network loss؛ **DEFERRED** حتى استقرار Windows، دون حذف.
