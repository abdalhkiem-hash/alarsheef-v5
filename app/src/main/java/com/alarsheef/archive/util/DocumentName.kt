package com.alarsheef.archive.util

import com.alarsheef.archive.ai.DocumentContentGate

/**
 * اسم المستند بعد الأرشفة، من نص الورقة لا من اسم الملف.
 *
 * الترتيب ثابت، والحقل الغائب يُسقط:
 * `النوع_الجهة_التاريخ_المبلغ_رقم-الورقة`
 *
 * رقم الورقة (المستند، الإشعار، السند، الفاتورة، ثم «الرقم») يسبق رقم الحوالة.
 * رقم الحوالة يدخل الاسم فقط إذا لم يوجد رقم ورقة، ويبقى في النص للبحث دائماً.
 * مبلغ الحساب يدخل الاسم، والعمولة لا تدخل. مدين ودائن نوعان مختلفان.
 */
object DocumentName {

    /** نوع يضيفه المستخدم: الاسم كما يريده في أول الملف، وكلمات تظهر على الورقة. */
    data class UserType(val name: String, val keywords: List<String>)

    data class Fields(
        val type: String,
        val party: String?,
        val date: String?,
        val amount: String?,
        val currency: String?,
        /** الرقم الذي يدخل الاسم. */
        val nameReference: String?,
        /** رقم الحوالة إن وُجد، للبحث. قد يطابق [nameReference] إذا كان هو رقم الورقة الوحيد. */
        val transferNumber: String?,
        /** الجهة من دليل صريح (عنوان أو بادئة جهة)؛ false = سطر قصير فقط، فتتقدّم عليه جهة السحابة. */
        val partyStrong: Boolean = true,
        /** كل الأرقام المكتوبة على الورقة: يُتحقق بها من مبلغ السحابة. */
        val numbers: Set<String> = emptySet(),
        /** كشف حركة الصندوق: مبالغ كثيرة، فلا مبلغ واحد تؤكده السحابة. */
        val manyAmounts: Boolean = false,
    ) {
        /** جهة أو مبلغ أو رقم: يستحق اسماً ذكياً لا بادئة مؤقتة فقط. */
        fun isRich(): Boolean = party != null || amount != null || nameReference != null
    }

    private val PARTY_LABELS = listOf("عميلنا", "اسم العميل", "العميل", "المستفيد", "المرسل", "الجهة")
    private val ORG_PREFIXES = listOf("شركة", "بنك", "مكتب", "مؤسسة", "المخزن", "محلات", "محل", "معرض", "مصنع")
    private val PARTY_STOP = setOf(
        "سند", "اشعار", "دائن", "مدين", "فاتوره", "حواله", "حوالات", "تحويل", "ايصال",
        "تاريخ", "مبلغ", "ريال", "حساب", "عموله", "اجمالي", "دولار", "سعودي", "يمني",
        "رقم", "الصافي", "صافي", "الرسوم", "الحاله", "معلقه", "مقبوله", "ضريبيه",
        "ارسال", "استلام", "الجوال", "لمشترك",
        "امر", "صرف", "شراء", "تسويه", "علاجات",
        // عناوين حقول تظهر وحدها في سطر حين يفصل OCR العمود عن قيمه (لقطات جوالي/المحافظ):
        // كانت تصير «الجهة» فيخرج اسم مثل «حوالة_إلى_...» أو «مستند_مرجع-المصدر_...».
        "الى", "من", "مرجع", "المصدر", "المصدريه", "المنظمه", "منظمه", "الوجهه", "وقت", "العمليه",
        "كود", "المستلم", "الاسم", "لاسم", "الاول", "الاب", "الجد", "الرباعي", "لجوال", "جوال",
        "محفظه", "المبلغ", "لمبلغ", "لعموله", "لحاله", "البيان", "ملاحظات", "الفرع", "الموظف",
        "الريال", "السعودي", "اليمني", "الدولار", "التاريخ", "الحساب", "تلفون", "هاتف",
        "المرسل", "المستفيد", "العميل", "عميلنا", "الجهه",
        "التحويل", "الاجمالي", "المحترم", "المحترمون", "المحترمين", "الاخ", "الاخوه", "السيد", "الساده",
    ).map { DocumentContentGate.normalizeWords(it) }.toSet()

    /** أرقام الورقة بالأولوية. رقم الحوالة ومرجع المصدر آخر الاحتياط. */
    private val PAPER_LABELS = listOf(
        "رقم المستند",
        "رقم الإشعار",
        "رقم السند",
        "رقم الفاتورة",
        "الرقم",
        "رقم الحركة",
        "كود العملية",
        "رقم العملية",
        "رقم المرجع",
        "المرجع",
    )
    private val TRANSFER_LABELS = listOf("رقم الحوالة", "رقم التحويل")
    private val SOURCE_REF_LABELS = listOf("مرجع المصدر")

    /** «إشعار دائن رقم 45» بعد تطبيع الهمزة: اشعار داين رقم 45. */
    private val TITLE_NUMBER = Regex(
        "(?<![\\p{L}\\p{N}])(" +
            listOf("إشعار دائن", "إشعار مدين", "فاتورة", "سند").joinToString("|") {
                Regex.escape(DocumentContentGate.normalizeLoose(it))
            } +
            ")\\s+رقم\\s*[:#\\-]?\\s*([\\p{L}\\p{N}][\\p{L}\\p{N}|\\-]*)"
    )

    private val ACCOUNT_LABELS = listOf("مبلغ الحساب", "المبلغ المحول", "صافي المبلغ", "الصافي", "المبلغ")
    private val COMMISSION_LABELS = listOf("العمولة", "الرسوم", "رسوم الخدمة")
    private val TOTAL_LABELS = listOf("الإجمالي", "المجموع", "اجمالي")

    private val MONEY = Regex("(\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)")
    private val VALUE_TOKEN = Regex("([\\p{L}\\p{N}][\\p{L}\\p{N}|\\-]*)")

    fun splitKeywords(raw: String): List<String> =
        raw.split('\n', ',', '،', ';', '؛')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    fun read(text: String, userTypes: List<UserType> = emptyList()): Fields {
        val loose = DocumentContentGate.normalizeLoose(
            text.replace('\u2212', '-').replace('\u2013', '-'),
            keepLatinCase = true,
        )
        val words = DocumentContentGate.normalizeWords(text)
        // التطبيع نفسه لكن سطرًا سطرًا: الرقم يُطلب في سطر عنوانه أو الذي يليه فقط
        val lined = text.lines().joinToString("\n") { line ->
            DocumentContentGate.normalizeLoose(
                line.replace('−', '-').replace('–', '-'),
                keepLatinCase = true,
            )
        }
        val transfer = firstLabeled(lined, TRANSFER_LABELS)
        val paper = paperNumber(lined) ?: transfer ?: firstLabeled(lined, SOURCE_REF_LABELS)
        val manyAmounts = containsPhrase(words, "حركه الصندوق") || containsPhrase(words, "كشف حساب")
        val money = if (manyAmounts) null else accountMoney(loose, lined)
        val strong = strongPartyOf(text)
        return Fields(
            type = resolveType(words, userTypes),
            party = strong ?: weakPartyOf(text),
            partyStrong = strong != null,
            date = dateOf(loose),
            amount = money?.first,
            currency = money?.second,
            nameReference = paper,
            transferNumber = transfer,
            numbers = MONEY.findAll(loose).map { ArchiveNaming.cleanAmount(it.value) }.toSet(),
            manyAmounts = manyAmounts,
        )
    }

    /**
     * يبني الاسم. حقول السحابة تملأ الفراغ فقط: لا تستبدل مبلغ الحساب ولا رقم الورقة ولا الجهة المقروءة.
     * @return null إذا لم يوجد ما يُحسّن الاسم المؤقت (لا جهة ولا مبلغ ولا رقم، والنوع ما زال «مستند»).
     */
    fun compose(
        fields: Fields,
        fallbackDate: String,
        pageNumber: Int = 1,
        gapVendor: String? = null,
        gapDate: String? = null,
        gapAmount: String? = null,
        gapCurrency: String? = null,
    ): String? {
        if (!fields.isRich() && fields.type == "مستند" && gapVendor.isNullOrBlank() && gapAmount.isNullOrBlank()) {
            return null
        }
        val type = ArchiveNaming.part(fields.type, 32).ifBlank { "مستند" }
        // الجهة: دليل الورقة الصريح أولًا، ثم جهة Gemini، ثم السطر القصير
        val cloudVendor = cleanVendor(gapVendor)
        val chosenParty = when {
            fields.party != null && fields.partyStrong -> fields.party
            cloudVendor != null -> cloudVendor
            else -> fields.party
        }
        val party = ArchiveNaming.part(chosenParty.orEmpty(), 40).ifBlank { null }
        // تاريخ الورقة يُقبل فقط إن كان معقولًا بالنسبة ليوم الأرشفة: السنة بخط اليد تُقرأ خطأ
        // كثيرًا (2021/2022/2024 لسندات وصلت في 2026). غير المعقول يُستبدل بيوم الأرشفة.
        val date = listOfNotNull(fields.date, ArchiveNaming.normalizeDate(gapDate?.let(::compactDate)))
            .firstOrNull { plausibleDate(it, fallbackDate) } ?: fallbackDate
        // مبلغ السحابة يُعتمد إن كان الرقم نفسه مكتوبًا على الورقة (فهم Gemini لأي رقم هو المبلغ، مؤكَّد بالنص)،
        // وإلا فمبلغ الورقة، ثم مبلغ السحابة لملء الفراغ
        val cloudAmount = gapAmount?.let { ArchiveNaming.cleanAmount(it) }?.takeIf { it.isNotBlank() && !isZero(it) }
        val confirmed = confirmedCloudAmount(fields, gapAmount)
        val amount = if (fields.manyAmounts) null else confirmed ?: fields.amount ?: cloudAmount
        val currency = when {
            confirmed != null -> gapCurrency?.let { currencyToken(it) ?: it }?.ifBlank { null } ?: fields.currency
            fields.amount != null -> fields.currency
            // عملة السحابة بالصيغة نفسها لعملة الورقة («ريال يمني» ← ر.ي)
            amount != null -> gapCurrency?.let { currencyToken(it) ?: it } ?: fields.currency
            else -> null
        }?.let { ArchiveNaming.part(it, 8) }?.ifBlank { null }
        val amountPart = amount?.let { it + currency.orEmpty() }
        val reference = fields.nameReference?.let { ArchiveNaming.part(it, 40) }?.ifBlank { null }
        val parts = listOfNotNull(type, party, date, amountPart, reference)
        var base = parts.joinToString("_")
        if (pageNumber > 1) base += "_ص$pageNumber"
        return ArchiveNaming.sanitize(base, maxLen = 140).ifBlank { null }
    }

    private fun resolveType(words: String, userTypes: List<UserType>): String {
        val user = userTypes
            .flatMap { type -> type.keywords.map { keyword -> type to DocumentContentGate.normalizeWords(keyword) } }
            .filter { (_, keyword) -> keyword.isNotBlank() && words.contains(keyword) }
            .maxByOrNull { (_, keyword) -> keyword.length }
            ?.first
        if (user != null) {
            val name = ArchiveNaming.part(user.name, 32)
            if (name.isNotBlank()) return name
        }
        return when {
            // كشف الصندوق يذكر فواتير وحوالات في سطوره: عنوانه يسبقها
            containsPhrase(words, "حركه الصندوق") -> "حركة-صندوق"
            containsPhrase(words, "اشعار دائن") -> "إشعار-دائن"
            containsPhrase(words, "اشعار مدين") -> "إشعار-مدين"
            containsPhrase(words, "فاتوره") -> "فاتورة"
            containsPhrase(words, "حواله") || containsPhrase(words, "حوالات") ||
                containsPhrase(words, "تحويل") || containsPhrase(words, "ارسال حواله") -> "حوالة"
            containsPhrase(words, "ايصال") || containsPhrase(words, "سند قبض") || containsPhrase(words, "سند استلام") -> "إيصال"
            containsPhrase(words, "حركه الصندوق") || containsPhrase(words, "حركه صندوق") || containsPhrase(words, "كشف حساب") -> "حركة-صندوق"
            containsPhrase(words, "عقد") -> "عقد"
            containsPhrase(words, "جواز") || containsPhrase(words, "رقم الهويه") -> "هوية"
            containsPhrase(words, "اشعار") -> "إشعار"
            else -> "مستند"
        }
    }

    private fun containsPhrase(words: String, phrase: String): Boolean {
        val n = DocumentContentGate.normalizeWords(phrase)
        if (n.isBlank()) return false
        return Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(n) + "(?![\\p{L}\\p{N}])").containsMatchIn(words)
    }

    private fun paperNumber(loose: String): String? {
        firstLabeled(loose, PAPER_LABELS)?.let { return it }
        val title = TITLE_NUMBER.find(loose) ?: return null
        return title.groupValues[2].ifBlank { null }
    }

    /**
     * قيمة الرقم بعد عنوانه: أول رمز فيه رقم، في بقية سطر العنوان ثم السطر التالي فقط.
     * كان يأخذ أي كلمة تلي العنوان ولو بعد سطور: «كود العملية ⏎ مرجع المصدر» أعطى «مرجع»،
     * و«رقم الإشعار ⏎ 2026/11/22 612306» أعطى «2026» من التاريخ. التاريخ والوقت يُتخطيان.
     */
    private fun firstLabeled(loose: String, labels: List<String>): String? {
        for (label in labels) {
            val n = DocumentContentGate.normalizeLoose(label)
            val regex = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(n) + "(?![\\p{L}\\p{N}])")
            for (match in regex.findAll(loose)) {
                valueNear(loose, match.range)?.let { return it }
            }
        }
        return null
    }

    private val DATE_OR_TIME = Regex(
        "\\d{1,4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,4}|\\d{1,2}:\\d{2}(?::\\d{2})?"
    )

    /** رقم جوال يمني (77/73/71/70/78 + 7 أرقام): يظهر قرب العناوين في الإشعارات وليس رقم الورقة. */
    private val MOBILE = Regex("7[01378][0-9]{7}")

    private fun numberIn(segment: String, last: Boolean = false): String? {
        val clean = DATE_OR_TIME.replace(segment, " ")
        val values = VALUE_TOKEN.findAll(clean).map { it.groupValues[1].trim('-', '|') }
            .filter { value -> !MOBILE.matches(value) && value.any { it.isDigit() } }
        return if (last) values.lastOrNull() else values.firstOrNull()
    }

    /**
     * الرقم في سطر عنوانه (بعده، ثم قبله: «K1Pu7mSk رقم الحوالة / كود العملية» في إشعارات جوالي)،
     * ثم في السطر التالي، ثم في السابق إن كان رمزًا واحدًا فقط.
     */
    private fun valueNear(lined: String, label: IntRange): String? {
        val lineStart = lined.lastIndexOf('\n', label.first) + 1
        val lineEnd = lined.indexOf('\n', label.last).let { if (it < 0) lined.length else it }
        numberIn(lined.substring(label.last + 1, lineEnd))?.let { return it }
        numberIn(lined.substring(lineStart, label.first), last = true)?.let { return it }
        val next = lined.substring(lineEnd).split('\n').firstOrNull { it.isNotBlank() }
        next?.let { numberIn(it) }?.let { return it }
        val previous = lined.substring(0, lineStart).split('\n').lastOrNull { it.isNotBlank() }?.trim() ?: return null
        return if (previous.contains(' ')) null else numberIn(previous)
    }

    /** شركات الصرافة تطبع مبلغ الحساب بين علامتين: «#329,500#». */
    private val HASHED by lazy { Regex("#\\s*" + MONEY.pattern + "\\s*#") }

    private fun accountMoney(loose: String, lined: String): Pair<String, String?>? {
        HASHED.find(loose)?.let { m ->
            val amount = ArchiveNaming.cleanAmount(m.groupValues[1])
            if (!isZero(amount)) return amount to currencyIn(loose.substring(maxOf(0, m.range.first - 14), m.range.first), loose)
        }
        labeledMoney(lined, ACCOUNT_LABELS)?.let { return it }
        currencyAdjacent(loose)?.let { return it }
        return labeledMoney(lined, TOTAL_LABELS)
    }

    private fun startsWithCommission(text: String): Boolean {
        val words = DocumentContentGate.normalizeWords(text.trimStart().take(24))
        return COMMISSION_LABELS.any { words.startsWith(DocumentContentGate.normalizeWords(it)) }
    }

    /** سطر ليس فيه إلا مبلغ (وعملة اختيارية). */
    private val MONEY_LINE by lazy {
        Regex("^[-+]?\\s*" + MONEY.pattern + "\\s*(?:" + CURRENCY_WORDS + ")?$", RegexOption.IGNORE_CASE)
    }

    /**
     * مبلغ بعنوانه، سطرًا سطرًا: بعد العنوان في سطره، ثم قبله («-726.00 YER المبلغ»)، ثم سطر مبلغ
     * مستقل تحته (ولو فصل بينهما عنوان بلا أرقام)، ثم فوقه. سطر العمولة والصفر والساعة والتاريخ لا تُقبل.
     */
    private fun labeledMoney(lined: String, labels: List<String>): Pair<String, String?>? {
        val lines = lined.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        for (label in labels) {
            val regex = Regex(
                "(?<![\\p{L}\\p{N}])" + Regex.escape(DocumentContentGate.normalizeLoose(label)) + "(?![\\p{L}\\p{N}])"
            )
            for ((i, line) in lines.withIndex()) {
                val at = regex.find(line) ?: continue
                moneyAt(lines, i, line, at.range)?.let { return it }
            }
        }
        return null
    }

    private fun moneyAt(lines: List<String>, i: Int, line: String, label: IntRange): Pair<String, String?>? {
        val whole = lines.joinToString(" ")
        fun result(raw: String, near: String): Pair<String, String?>? {
            val amount = ArchiveNaming.cleanAmount(raw)
            return if (amount.isBlank() || isZero(amount)) null else amount to currencyIn(near, whole)
        }
        val after = DATE_OR_TIME.replace(line.substring(label.last + 1), " ")
        MONEY.find(after)?.takeIf { it.range.first <= 30 }?.let { m ->
            val commission = startsWithCommission(after.substring(0, m.range.first)) ||
                startsWithCommission(after.substring(m.range.last + 1))
            if (!commission) result(m.value, after.substring(m.range.last + 1).take(24))?.let { return it }
        }
        val before = DATE_OR_TIME.replace(line.substring(0, label.first), " ")
        MONEY.findAll(before).lastOrNull()?.let { m ->
            result(m.value, before.substring(m.range.last + 1))?.let { return it }
        }
        // رأس جدول بأعمدة متتالية («مبلغ الحساب ⏎ عملة الحساب ⏎ العمولة ⏎ الإجمالي ⏎ 1,986,000»)
        for (j in i + 1..minOf(i + 4, lines.lastIndex)) {
            val next = lines[j]
            val money = MONEY_LINE.find(next)
            if (money != null) {
                val following = lines.getOrNull(j + 1).orEmpty()
                if (startsWithCommission(following)) break
                result(money.groupValues[1], "$next " + following.take(24))?.let { return it }
                break
            }
            if (next.any { it.isDigit() }) break
        }
        val previous = lines.getOrNull(i - 1) ?: return null
        val money = MONEY_LINE.find(previous) ?: return null
        return result(money.groupValues[1], previous)
    }

    private const val CURRENCY_WORDS = "yer|sar|usd|ريال\\s+سعودي|ريال\\s+يمني|دولار|ريال|سعودي|يمني|ر\\.?\\s*س|ر\\.?\\s*ي"

    /**
     * مبلغ بجانب عملة، ويتخطى سطر العمولة ورقم الورقة. الرقم قبل العملة أولًا («61,764 سعودي»)،
     * ثم العملة قبل الرقم («ريال ⏎ ١٥,٠٠٠» في رأس السند).
     */
    private fun currencyAdjacent(loose: String): Pair<String, String?>? {
        val numberFirst = Regex("-?" + MONEY.pattern + "\\s*(" + CURRENCY_WORDS + ")(?![\\p{L}])", RegexOption.IGNORE_CASE)
        val currencyFirst = Regex("(?<![\\p{L}])(" + CURRENCY_WORDS + ")\\s*-?" + MONEY.pattern + "(?![/\\-]\\d)", RegexOption.IGNORE_CASE)
        for ((regex, moneyGroup, currencyGroup) in listOf(
            Triple(numberFirst, 1, 2),
            Triple(currencyFirst, 2, 1),
        )) {
            for (match in regex.findAll(loose)) {
                val numberStart = match.groups[moneyGroup]?.range?.first ?: continue
                val before = loose.substring(maxOf(0, numberStart - 24), numberStart)
                val beforeWords = DocumentContentGate.normalizeWords(before)
                val commission = COMMISSION_LABELS.any { label ->
                    beforeWords.contains(DocumentContentGate.normalizeWords(label))
                }
                if (commission) continue
                // «الرقم: 46230 ⏎ ريال»: رقم السند يجاور كلمة العملة لكنه ليس مبلغًا
                if (REFERENCE_BEFORE.containsMatchIn(loose.substring(maxOf(0, numberStart - 12), numberStart))) continue
                // جوال أو هاتف أرضي (يبدأ بصفر) بجوار كلمة العملة في الترويسة ليس مبلغًا
                val raw = match.groupValues[moneyGroup]
                if (!raw.contains(',') && (MOBILE.matches(raw) || (raw.startsWith("0") && raw.length >= 6))) continue
                val amount = ArchiveNaming.cleanAmount(raw)
                if (amount.isBlank() || isZero(amount)) continue
                // «-360.00 YER العمولة»: العنوان بعد القيمة
                if (startsWithCommission(loose.substring(match.range.last + 1))) continue
                return amount to currencyToken(match.groupValues[currencyGroup])
            }
        }
        return null
    }

    private val REFERENCE_BEFORE = Regex("(?<![\\p{L}])(?:ال)?رقم[^\\p{L}\\d]*$")

    private fun currencyIn(near: String, whole: String): String? {
        val token = currencyToken(near)
        if (token != null && token != "ريال") return token
        // «ريال» مجردة قرب الرقم: نوعها من الورقة إن لم تذكر إلا نوعًا واحدًا
        val n = DocumentContentGate.normalizeLoose(whole)
        val saudi = n.contains("ريال سعودي")
        val yemeni = n.contains("ريال يمني")
        if (token == "ريال") return if (yemeni && !saudi) "ر.ي" else if (saudi && !yemeni) "ر.س" else token
        return currencyToken(whole)
    }

    /** «ر.ي» و«ر.س» لا تُقرآن من داخل كلمة «ريال». */
    private fun abbrev(letter: String) =
        Regex("(?<![\\p{L}\\p{N}])ر\\.?\\s*$letter(?![\\p{L}\\p{N}])")

    /** «سعودي» أو «يمني» وحدها بعد المبلغ (عمود «عملة الحساب» في إشعارات الصرافة). */
    private val BARE_SAR = Regex("(?<![\\p{L}])سعودي(?![\\p{L}])")
    private val BARE_YER = Regex("(?<![\\p{L}])يمني(?![\\p{L}])")

    private fun currencyToken(text: String): String? {
        val n = DocumentContentGate.normalizeLoose(text)
        return when {
            n.contains("ريال سعودي") || abbrev("س").containsMatchIn(n) || n.contains("sar") ||
                BARE_SAR.containsMatchIn(n) -> "ر.س"
            n.contains("ريال يمني") || abbrev("ي").containsMatchIn(n) || n.contains("yer") ||
                BARE_YER.containsMatchIn(n) -> "ر.ي"
            n.contains("دولار") || n.contains("usd") -> "دولار"
            n.contains("ريال") -> "ريال"
            else -> null
        }
    }

    /**
     * جهة Gemini مختصرة: النموذج الخفيف يحشو أحيانًا نص الترويسة كله في الحقل.
     * يُؤخذ ما قبل أول فاصل («/» أو «|» أو سطر جديد)، وبحد أقصى 5 كلمات.
     */
    private fun cleanVendor(raw: String?): String? {
        fun arabic(word: String) = word.any { it in '؀'..'ۿ' }
        val segments = raw?.split('/', '|', '\n')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        // الاسم العربي أولًا إن ذُكر الاسمان («Super Feed / سوبر فيد لصناعة الأعلاف»)
        val segment = segments.firstOrNull { s -> s.split(Regex("\\s+")).any(::arabic) } ?: segments.firstOrNull()
        val words = segment.orEmpty().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val picked = if (words.any(::arabic)) {
            words.dropWhile { !arabic(it) }.takeWhile(::arabic)
        } else {
            words
        }
        return picked.take(5).joinToString(" ").ifBlank { null }
    }

    /**
     * مبلغ السحابة إن كان مكتوبًا على الورقة، إلا:
     * - كشفًا متعدد المبالغ.
     * - إجماليًا يشمل العمولة: الفرق بينه وبين مبلغ الورقة رسم مكتوب عليها (200,000 = 199,500 + 500)،
     *   فمبلغ الحساب هو الذي يدخل الاسم.
     */
    private fun confirmedCloudAmount(fields: Fields, gapAmount: String?): String? {
        val cloud = gapAmount?.let { ArchiveNaming.cleanAmount(it) }?.takeIf { it.isNotBlank() && !isZero(it) } ?: return null
        if (fields.manyAmounts || cloud !in fields.numbers) return null
        val paper = fields.amount?.toBigDecimalOrNull() ?: return cloud
        val fee = (cloud.toBigDecimalOrNull() ?: return cloud) - paper
        val feeWritten = fee.signum() > 0 && fee < paper &&
            ArchiveNaming.cleanAmount(fee.toPlainString()) in fields.numbers
        return if (feeWritten) null else cloud
    }

    private fun isZero(amount: String): Boolean = amount.none { it in '1'..'9' }

    /** مبلغ السحابة مكتوب على الورقة لكنه غائب عن الاسم: الاسم بُني بمبلغ خاطئ (عمولة أو ساعة). */
    fun nameMissesAmount(fileName: String, text: String, cloudAmount: String?): Boolean {
        val fields = read(text)
        if (fields.manyAmounts) {
            return Regex("_[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9.]+(?:ر\\.|ريال|دولار|[$])").containsMatchIn(fileName)
        }
        val amount = confirmedCloudAmount(fields, cloudAmount) ?: fields.amount ?: return false
        // المبلغ يلي التاريخ مباشرة؛ رقم الورقة في آخر الاسم قد يطابقه مصادفة
        return !Regex("_[0-9]{4}-[0-9]{2}-[0-9]{2}_" + Regex.escape(amount) + "(?![0-9.]*[0-9])")
            .containsMatchIn(fileName.substringBeforeLast('.'))
    }

    /** أقصى عمر لورقة تُؤرشف متأخرة؛ ما هو أقدم يُعدّ سنة مقروءة خطأ. */
    private const val MAX_PAPER_AGE_DAYS = 400L

    internal fun plausibleDate(date: String, archiveDate: String): Boolean = runCatching {
        val d = java.time.LocalDate.parse(date)
        val archive = java.time.LocalDate.parse(archiveDate)
        !d.isAfter(archive.plusDays(1)) && !d.isBefore(archive.minusDays(MAX_PAPER_AGE_DAYS))
    }.getOrDefault(true)

    /** «١٠ / ١ / ٢٠٢١» ← «10/1/2021»: مسافات حول الفواصل كانت تُسقط التاريخ كله. */
    private fun compactDate(text: String): String =
        Regex("(\\d)\\s*([/\\-.])\\s*(?=\\d)").replace(DocumentContentGate.normalizeLoose(text), "$1$2")

    private fun dateOf(rawLoose: String): String? {
        val loose = compactDate(rawLoose)
        val labeled = Regex("تاريخ\\s*[:#\\-]?\\s*(\\d{1,4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,4})").find(loose)
        ArchiveNaming.normalizeDate(labeled?.groupValues?.get(1))?.let { return it }
        val any = Regex("(?<!\\d)(\\d{4}[/\\-.]\\d{1,2}[/\\-.]\\d{1,2}|\\d{1,2}[/\\-.]\\d{1,2}[/\\-.]\\d{4})(?!\\d)")
        for (match in any.findAll(loose)) {
            ArchiveNaming.normalizeDate(match.value)?.let { return it }
        }
        return null
    }

    /** جهة بدليل صريح: بعد عنوان («عميلنا:»، «المستفيد:») أو سطر يبدأ ببادئة جهة («شركة»، «محلات»). */
    private fun strongPartyOf(original: String): String? {
        val lines = original.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(12)
        for (line in lines) {
            val originalWords = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val normalized = originalWords.map { DocumentContentGate.normalizeWords(it) }
            for (label in PARTY_LABELS) {
                val n = DocumentContentGate.normalizeWords(label)
                val at = normalized.indexOfFirst { it == n }
                if (at < 0) continue
                takeName(originalWords.drop(at + 1), normalized.drop(at + 1))?.let { return it }
            }
        }
        for (line in lines) {
            val originalWords = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (originalWords.isEmpty()) continue
            val head = DocumentContentGate.normalizeWords(originalWords.first())
            val prefix = ORG_PREFIXES.firstOrNull { DocumentContentGate.normalizeWords(it) == head } ?: continue
            val restOriginal = originalWords.drop(1)
            val restNormal = restOriginal.map { DocumentContentGate.normalizeWords(it) }
            val name = takeName(restOriginal, restNormal) ?: continue
            return ArchiveNaming.part("$prefix $name", 40).ifBlank { null }
        }
        return null
    }

    /**
     * جهة ضعيفة الدليل: أول سطر قصير بلا أرقام ولا كلمات حقول. تصيب في الأوراق البسيطة
     * («القاسمي») وتخطئ في الأوراق المزدحمة («أمام الهتار للصرافه»، «المحترمون»)، فجهة Gemini تتقدّم عليها.
     */
    private fun weakPartyOf(original: String): String? {
        val lines = original.lines().map { it.trim() }.filter { it.isNotEmpty() }.take(12)
        for (line in lines) {
            val originalWords = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (originalWords.size !in 1..3) continue
            val normalized = originalWords.map { DocumentContentGate.normalizeWords(it) }
            val stopped = normalized.any { word ->
                word in PARTY_STOP || word.any { ch -> ch.isDigit() } || word.length < 3
            }
            if (stopped) continue
            val foreign = normalized.any { word -> word.any { ch -> ch !in '\u0600'..'\u06FF' } }
            if (foreign) continue
            return ArchiveNaming.part(originalWords.joinToString(" "), 40).ifBlank { null }
        }
        return null
    }

    private fun takeName(original: List<String>, normalized: List<String>): String? {
        val kept = ArrayList<String>()
        for (i in original.indices) {
            val n = normalized[i]
            if (n.isBlank() || n in PARTY_STOP || n.any { it.isDigit() }) break
            if (n.length < 2) break
            kept += original[i].trim(':', '-', '،', ',')
            if (kept.size == 4) break
        }
        val joined = kept.joinToString(" ").trim()
        return joined.ifBlank { null }
    }
}
