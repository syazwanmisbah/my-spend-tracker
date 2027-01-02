package com.personal.spendtracker

import java.util.Locale

object TransactionParser {
    val allowedPackages = setOf(
        "com.maybank2u.life",
        "my.com.maybank2u",
        "com.samsung.android.spay",
        "com.samsung.android.spayfw",
        "com.shopee.my",
        "com.shopeepay.my",
        "my.com.tngdigital.ewallet",
        "com.cimb.cimbocto",
        "com.justgodigital",
        "com.google.android.apps.messaging"
    )

    private val rxOpts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

    private const val FOREIGN_ISO_CODES =
        "USD|SGD|JPY|THB|IDR|EUR|GBP|AUD|CNY|RMB|HKD|TWD|KRW|VND|PHP|INR|BND|CHF|CAD|NZD|AED|SAR|QAR|TRY|ZAR|MOP|LAK|KHR|MMK|NPR|LKR|PKR|BDT|NOK|SEK|DKK|PLN|CZK|HUF"

    // Case-sensitive: 3-letter ISO codes must be capital letters (e.g. "JPY 1,500", "THB 200", "SEK 125.00").
    // Currency symbols and explicit prefixes like "S$ 18.50", "Rp 150.000", "€15.00", "$24.90" are also matched.
    private val foreignPrefixAmountRegex = Regex(
        """(?:(?<![A-Za-z0-9])(?:$FOREIGN_ISO_CODES)\s*\d+(?:,\d{3})*(?:\.\d+)?|(?<![A-Za-z])(?:US\$|S\$|A\$|HK\$|NT\$|NZ\$|C\$|B\$|Rp\.?|RP\.?|Rs\.?|RS\.?)\s*\d[\d,.]*|[€£¥₩฿₫₱₹]\s*\d[\d,.]*|(?<![A-Za-z0-9])\$(?=\s*\d)\s*\d[\d,.]*)"""
    )

    // Case-sensitive: numeric amounts followed by an uppercase ISO code or currency symbol (e.g. "1,500 JPY", "320.00 THB", "15€")
    private val foreignSuffixAmountRegex = Regex(
        """(?<!\S)\d[\d,.]*\s*(?:(?:$FOREIGN_ISO_CODES)(?![A-Za-z0-9])|[€£¥₩฿₫₱₹])"""
    )

    // Case-sensitive token extractor for debug logging
    private val foreignCodeTokenRegex = Regex(
        """\b($FOREIGN_ISO_CODES)\b|(US\$|S\$|A\$|HK\$|NT\$|NZ\$|C\$|B\$|Rp|RP|Rs|RS)|([€£¥₩฿₫₱₹$])"""
    )

    // Matches Malaysian section numbers ("Seksyen 7" -> "SEK 7") when written as SEK + whole integer
    private val malaysianSekWholeNumberRegex = Regex("""^SEK\s*\d+$""")

    private val refTailStripRegex = Regex(
        """\b(?:REF|Reference|Approval|Auth|Trace| Stan)\s*[:#-]?\s*[A-Za-z0-9\-/]+""",
        RegexOption.IGNORE_CASE
    )

    private val maeCard = Regex(
        """You(?:'ve|’ve|\s+have)\s+(?:just\s+)?spent\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+at\s+(.+?)(?:\s+with\s+your\b.*|$)""",
        rxOpts
    )
    private val maeScanPay = Regex(
        """Successful\s+payment\s+of\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)(?:\.?\s*REF:.*|$)""",
        rxOpts
    )
    private val maePaidVariant = Regex(
        """(?:M2U:\s*)?(?:You(?:'ve|’ve|\s+have)\s+(?:successfully\s+|just\s+)?paid|Payment\s+made(?:\s+of)?)\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)(?:\.?\s*REF:.*|\s+on\s+\d.*|\s+is\s+successful.*|$)""",
        rxOpts
    )
    private val maePaymentSuccessful = Regex(
        """(?:M2U:\s*)?Payment\s+of\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)\s+(?:is|was)\s+successful\b.*""",
        rxOpts
    )
    private val maeTransferVariant = Regex(
        """(?:You(?:'ve|’ve|\s+have)\s+(?:successfully\s+|just\s+)?transferred|(?:Successful|DuitNow)\s+transfer\s+of)\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)(?:\s+account\s+ending\b.*|\.?\s*REF:.*|$)""",
        rxOpts
    )
    private val anyRmAmount = Regex("""(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)

    private val spayMerchantFirst = Regex(
        """^(.+?)\s+(?:MYR|RM)\s*([\d,]+(?:\.\d{1,2})?)$""",
        RegexOption.IGNORE_CASE
    )
    private val spayAmountFirst = Regex(
        """^(?:MYR|RM)\s*([\d,]+(?:\.\d{1,2})?)(?:\s+(?:[-•/]+|at\b|to\b)\s*(.+))?$""",
        RegexOption.IGNORE_CASE
    )
    private val spaySentence = Regex(
        """(?:paid|spent|payment\s+of)\s+(?:MYR|RM)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)(?:\.\s+(?:Tap|View|Thank|Check)\b|$)""",
        rxOpts
    )

    private val spayExplicitQrRegex = Regex(
        """\b(?:QR|DuitNow|Scan\s*(?:&|and)\s*Pay)\b""",
        RegexOption.IGNORE_CASE
    )
    private val cardNetworkWordRegex = Regex(
        """\b(?:credit|debit|visa|mastercard|amex|card)\b""",
        RegexOption.IGNORE_CASE
    )

    // Terminators preserve internal dots in shop names such as "MR. D.I.Y. SDN. BHD."
    private val shopeePaidTo = Regex(
        """(?:You(?:'ve|’ve|\s+have)?\s+(?:successfully\s+|just\s+)?paid|Anda\s+telah\s+membayar)\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at|for|kepada)\s+(.+?)(?:\.?\s+(?:via|using|with)\b|\s+on\s+\d|\.\s+(?:You\b|Tap\b|View\b|Check\b|Thank\b|Order\b|Transaction\b|Sila\b|Terima\b)|\.?\s*REF:|!|$)""",
        rxOpts
    )
    private val shopeePaymentOf = Regex(
        """(?:Successful\s+payment|Your\s+payment|Payment|Bayaran)\s+(?:sebanyak\s+|of\s+)(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at|for|kepada)\s+(.+?)(?:\s+is\s+successful|\s+was\s+successful|\s+has\s+been\s+completed|\s+telah\s+berjaya|\.\s+(?:You\b|Tap\b|View\b|Check\b|Thank\b)|\.?\s*REF:|!|$)""",
        rxOpts
    )
    private val shopeeDeducted = Regex(
        """(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:has\s+been\s+paid|was\s+paid|paid|was\s+deducted)\s+(?:to|at|for)\s+(.+?)(?:\s+on\s+\d|\.\s+(?:You\b|Tap\b|View\b|Check\b|Thank\b)|\.?\s*REF:|!|$)""",
        rxOpts
    )

    private val tngToll = Regex(
        """(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+was\s+deducted\s+via\s+RFID(?:\s+for\s+toll\s+payment)?""",
        rxOpts
    )
    private val tngMerchant = Regex(
        """(?:payment\s+of|paid)\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)(?:\s+on\s+\d.*|\.?\s*REF:.*|$)""",
        rxOpts
    )
    private val justGoToll = Regex(
        """(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+charged\s+at\s+(.+?)\s+on\s+\d{1,2}[-/\s]""",
        rxOpts
    )
    private val cimbQr = Regex(
        """Successful\s+DuitNow\s+QR\s+for\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)\s+on\s+\d{1,2}[-/\s]""",
        rxOpts
    )
    private val cimbAcct = Regex(
        """DuitNow\s+to\s+Acct\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)\s+on\s+\d{1,2}[-/\s]""",
        rxOpts
    )
    private val smsBill = Regex(
        """RM0(?:\.00)?\s+([A-Za-z0-9]+):\s+Thank\s+you\s+for\s+your\s+payment\s+of\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)""",
        rxOpts
    )

    // Word-boundary category matchers (evaluated in priority order on merchant name only)
    private val catFoodDelivery = Regex(
        """\b(?:grab\s*\*?\s*food|food\s*panda|shopee\s*food)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catGroceryDelivery = Regex(
        """\b(?:grab\s*\*?\s*mart|panda\s*mart)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catGroceries = Regex(
        """\b(?:lotus(?:'s|’s)?|jaya\s+grocer|village\s+grocer|99\s*speedmart|speedmart|kk\s+super(?:\s*mart)?|econsave|mydin|giant|aeon\s+big|nsk|hero\s*market|cold\s+storage|mercato|st\s+rosyam)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catFood = Regex(
        """\b(?:family\s*mart|coffee\s*bot|coffee|kopi|cafe|kafe|mamak|nasi|restoran|restaurant|bistro|warung|gerai|medan\s+selera|kfc|mcdonald(?:'s|’s)?|mcd|burger\s+king|texas\s+chicken|a&w|subway|domino(?:'s|’s)?|pizza|burger|sushi|ramen|tealive|mixue|chagee|zus|gigi\s+coffee|starbucks|cbtl|kenangan|richiamo|old\s*town|oriental\s+kopi|secret\s+recipe|bakery|roti|baker(?:'s|’s)?\s+cottage|7-?eleven|mynews|cu\s+mart|food|makan|ayam|satay|cendol|laksa)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catBills = Regex(
        """\b(?:unifi|bills?|tnb|tenaga\s+nasional|air\s+selangor|syabas|indah\s+water|iwk|maxis|hotlink|celcom|celcomdigi|mydigi|digi|u\s*mobile|yes\s+[45]g|time\s+dotcom|time\s+internet|astro|telekom|tm|ptptn|cuckoo|coway|ranhill|saj|sesb)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catTransport = Regex(
        """\b(?:toll|rfid|anpr|justgo|plus\s+highway|shell|petronas|setel|petron|caltex|bhp|bhpetrol|grab|grabcar|grabexpress|airasia\s+ride|indrive|lalamove|rapid\s*kl|mrt|lrt|ktmb|komuter|klia\s+ekspres|parking|jomparking|flexiparking)\b""",
        RegexOption.IGNORE_CASE
    )
    private val catShopping = Regex(
        """\b(?:shopee|lazada|tiktok\s+shop|zalora|shein|taobao|parkson|sogo|isetan|aeon|guardian|watsons|caring\s+pharmacy|big\s+pharmacy|alpro|uniqlo|padini|brands\s+outlet|cotton\s+on|h&m|zara|decathlon|sports\s+direct|ikea|daiso|eco-?shop|ninso|popular|kinokuniya|senheng|senq|harvey\s+norman|machines|switch|courts|mr\.?\s*d\.?i\.?y|diy|mall)\b""",
        RegexOption.IGNORE_CASE
    )

    private fun isMaeNonExpense(title: String, text: String): Boolean {
        val combined = "$title $text"
        return combined.contains("Secure2u", true) ||
            combined.contains("approve", true) ||
            combined.contains("authoris", true) ||
            combined.contains("authoriz", true) ||
            combined.contains("pending", true) ||
            combined.contains("cooling-off", true) ||
            combined.contains("OTP", true) ||
            combined.contains("TAC", true) ||
            combined.contains("unsuccessful", true) ||
            combined.contains("failed", true) ||
            combined.contains("declined", true) ||
            combined.contains("rejected", true) ||
            combined.contains("cancelled", true) ||
            combined.contains("canceled", true) ||
            combined.contains("reversed", true) ||
            combined.contains("refund", true) ||
            combined.contains("insufficient", true) ||
            combined.contains("topped up", true) ||
            combined.contains("received", true) ||
            combined.contains("credited", true) ||
            combined.contains("to you", true) ||
            combined.contains("rewards are back", true) ||
            combined.contains("min spend", true) ||
            combined.contains("min. spend", true) ||
            combined.contains("cashback", true) ||
            combined.contains("voucher", true)
    }

    private fun isSpayPromo(title: String, text: String): Boolean {
        val combined = "$title $text"
        return combined.contains("Activate", true) ||
            combined.contains("Convenient", true) ||
            combined.contains("Promo", true) ||
            combined.contains("Earn up to", true) ||
            combined.contains("earned", true) && combined.contains("points", true) ||
            combined.contains("Cashback", true) ||
            combined.contains("Reward", true) ||
            combined.contains("Voucher", true) ||
            combined.contains("Discount", true) ||
            combined.contains("Spin", true) ||
            combined.contains("added to Samsung", true) ||
            combined.contains("linked", true) ||
            combined.contains("verification", true) ||
            combined.contains("expired", true) ||
            combined.contains("failed", true) ||
            combined.contains("declined", true) ||
            combined.contains("OTP", true)
    }

    /**
     * Detects when a payment notification contains a foreign-currency amount (e.g. JPY, THB, SGD,
     * USD, EUR, SEK, S$, €, £, ¥, Rp, $).
     *
     * Rules:
     * - 3-letter ISO currency codes match ONLY when written in capital letters (so "Try 1 more time" is ignored).
     * - "SEK" followed by a whole number in a notification that also has an RM/MYR amount is treated as a
     *   Malaysian section number (e.g. "99 SPEEDMART SEK 7"), not Swedish krona.
     * - SMS messaging packages are intentionally excluded here so SMS privacy remains unchanged.
     */
    fun detectForeignCurrency(pkg: String, title: String, text: String): String? {
        if (pkg == "com.google.android.apps.messaging" || pkg == "com.samsung.android.messaging") {
            return null
        }
        val cleanText = text.replace("\n", " ").replace(Regex("""\s+"""), " ").trim()
        if (cleanText.isBlank() && title.isBlank()) return null

        val combined = "$title $cleanText".replace(refTailStripRegex, " ")
        val hasRmOrMyr = anyRmAmount.containsMatchIn(combined)

        val candidates = sequenceOf(
            foreignPrefixAmountRegex.findAll(combined),
            foreignSuffixAmountRegex.findAll(combined)
        ).flatten()

        for (match in candidates) {
            val snippet = match.value.trim()
            if (hasRmOrMyr && malaysianSekWholeNumberRegex.matches(snippet)) {
                continue
            }
            val tokenMatch = foreignCodeTokenRegex.find(snippet)
            val rawToken = tokenMatch?.value?.trim().orEmpty()
            return if (rawToken.isNotBlank()) rawToken.uppercase(Locale.US) else "FX"
        }

        return null
    }

    /**
     * True when a Samsung Wallet notification is a QR / MAE wallet payment (even if RM/MYR is visible),
     * ensuring Samsung Wallet QR payments never count as any credit card.
     */
    fun isSamsungWalletQr(title: String, text: String): Boolean {
        val cleanTitle = title.trim()
        val combined = "$cleanTitle $text"
        if (spayExplicitQrRegex.containsMatchIn(combined)) return true

        val hasCardWord = cardNetworkWordRegex.containsMatchIn(cleanTitle)
        if (!hasCardWord) {
            if (Regex("""\bMAE\b""", RegexOption.IGNORE_CASE).containsMatchIn(combined) ||
                cleanTitle.equals("Maybank", ignoreCase = true) ||
                cleanTitle.equals("Maybank2u", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    fun detectBlindQrProvider(pkg: String, title: String, text: String): String? {
        val cleanText = text.replace("\n", " ").trim()
        val combined = "$title $cleanText"

        if (anyRmAmount.containsMatchIn(combined)) return null
        if (detectForeignCurrency(pkg, title, cleanText) != null) return null

        if (pkg == "com.samsung.android.spay" || pkg == "com.samsung.android.spayfw") {
            if (cleanText.isBlank() || isSpayPromo(title, cleanText)) return null
            if (cardNetworkWordRegex.containsMatchIn(title) && !spayExplicitQrRegex.containsMatchIn(combined)) {
                return null
            }

            val hasCompletionPhrase = combined.contains("Payment completed", true) ||
                combined.contains("Payment complete", true) ||
                combined.contains("Payment successful", true) ||
                combined.contains("Payment made", true) ||
                combined.contains("Transaction completed", true) ||
                combined.contains("Transaction successful", true) ||
                combined.contains("QR payment completed", true) ||
                combined.contains("QR payment successful", true) ||
                combined.contains("Bayaran berjaya", true) ||
                combined.contains("Pembayaran berjaya", true)

            if (!hasCompletionPhrase) return null

            return when {
                combined.contains("Shopee", true) -> "ShopeePay QR"
                combined.contains("Maybank", true) || combined.contains("MAE", true) -> "Maybank QR"
                else -> "Samsung Wallet QR"
            }
        }

        if (pkg == "com.shopeepay.my" || pkg == "com.shopee.my") {
            val isBlindPaymentTitle = title.equals("Payment Successful", true) ||
                title.equals("Bayaran Berjaya", true) ||
                title.equals("ShopeePay Payment", true)
            val looksCompleted = cleanText.contains("payment", true) &&
                (cleanText.contains("successful", true) || cleanText.contains("completed", true)) &&
                !cleanText.contains("voucher", true) &&
                !cleanText.contains("coin", true)
            if (isBlindPaymentTitle && looksCompleted) {
                return "ShopeePay QR"
            }
        }

        return null
    }

    fun suggestCategory(merchant: String, @Suppress("UNUSED_PARAMETER") source: String): String {
        val m = merchant.trim()
        if (m.isBlank()) return "Other"
        return when {
            catFoodDelivery.containsMatchIn(m) -> "Food"
            catGroceryDelivery.containsMatchIn(m) -> "Groceries"
            catGroceries.containsMatchIn(m) -> "Groceries"
            catFood.containsMatchIn(m) -> "Food"
            catBills.containsMatchIn(m) -> "Bills"
            catTransport.containsMatchIn(m) -> "Transport"
            catShopping.containsMatchIn(m) -> "Shopping"
            else -> "Other"
        }
    }

    private fun resolveMaeCardMethod(title: String, fullText: String): String {
        val cardTail = Regex("""\bwith\s+your\b.*$""", rxOpts).find(fullText)?.value.orEmpty()
        val cardDescriptor = "$title $cardTail".trim()
        return when (val match = CardAccountsRegistry.classifyCardText(cardDescriptor)) {
            is CardMatchResult.Unique -> match.card.name
            is CardMatchResult.Ambiguous -> ""
            is CardMatchResult.None -> {
                if (cardDescriptor.contains("debit", ignoreCase = true)) {
                    CardAccountsRegistry.OTHER_NON_CARD_METHOD
                } else {
                    ""
                }
            }
        }
    }

    private fun resolveSamsungTapCardMethod(title: String): String {
        val cleanTitle = title.trim()
        val isGenericWalletTitle = cleanTitle.isBlank() ||
            cleanTitle.equals("Samsung Wallet", ignoreCase = true) ||
            cleanTitle.equals("Samsung Pay", ignoreCase = true)
        if (isGenericWalletTitle) {
            return ""
        }
        return when (val match = CardAccountsRegistry.classifyCardText(cleanTitle)) {
            is CardMatchResult.Unique -> match.card.name
            is CardMatchResult.Ambiguous -> ""
            is CardMatchResult.None -> {
                if (cleanTitle.contains("debit", ignoreCase = true)) {
                    CardAccountsRegistry.OTHER_NON_CARD_METHOD
                } else {
                    ""
                }
            }
        }
    }

    fun parse(pkg: String, title: String, text: String, timestamp: Long): Expense? {
        if (pkg !in allowedPackages || text.isBlank()) return null

        val cleanText = text.replace("\n", " ").replace(Regex("""\s+"""), " ").trim()
        if (detectForeignCurrency(pkg, title, cleanText) != null) return null

        val combined = "$title $cleanText"

        return when (pkg) {
            "com.maybank2u.life", "my.com.maybank2u" -> {
                if (isMaeNonExpense(title, cleanText)) return null

                maeCard.find(cleanText)?.let {
                    val cardMethod = resolveMaeCardMethod(title, cleanText)
                    return make(
                        raw = it.groupValues[1],
                        merchant = it.groupValues[2],
                        source = "Maybank Card",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = cardMethod
                    )
                }
                maeScanPay.find(cleanText)?.let {
                    return make(
                        raw = it.groupValues[1],
                        merchant = it.groupValues[2],
                        source = "MAE Scan & Pay",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    )
                }
                maePaidVariant.find(cleanText)?.let {
                    return make(
                        raw = it.groupValues[1],
                        merchant = it.groupValues[2],
                        source = "MAE Scan & Pay",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    )
                }
                maePaymentSuccessful.find(cleanText)?.let {
                    return make(
                        raw = it.groupValues[1],
                        merchant = it.groupValues[2],
                        source = "MAE Scan & Pay",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    )
                }
                maeTransferVariant.find(cleanText)?.let {
                    val recipient = it.groupValues[2]
                    if (recipient.contains("Touch n Go", true)) return null
                    return make(
                        raw = it.groupValues[1],
                        merchant = recipient,
                        source = "MAE QR / Transfer",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    )
                }

                val hasPaymentContext = title.contains("Scan", true) ||
                    title.contains("QR", true) ||
                    title.contains("Payment", true) ||
                    title.contains("Transaction", true)
                val hasCompletedVerb = cleanText.contains("successful", true) ||
                    cleanText.contains("payment made", true) ||
                    cleanText.contains("just spent", true) ||
                    cleanText.contains("paid", true) ||
                    cleanText.contains("REF:", true)
                if (hasPaymentContext && hasCompletedVerb) {
                    anyRmAmount.find(cleanText)?.let { amtMatch ->
                        val fallbackShop = Regex(
                            """\b(?:to|at)\s+(.+?)(?:\.?\s*REF:|\.\s+(?:View|Tap|Not\s+you)\b|$)""",
                            RegexOption.IGNORE_CASE
                        ).find(cleanText)?.groupValues?.get(1) ?: "MAE QR Payment"
                        return make(
                            raw = amtMatch.groupValues[1],
                            merchant = fallbackShop,
                            source = "MAE Scan & Pay",
                            pkg = pkg,
                            ts = timestamp,
                            paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                        )
                    }
                }
                null
            }

            "com.samsung.android.spay", "com.samsung.android.spayfw" -> {
                if (isSpayPromo(title, cleanText)) return null
                val stripped = cleanText
                    .replace(Regex("""\.?\s*Tap\s+(?:for|to\s+view)\s+details\.?""", RegexOption.IGNORE_CASE), "")
                    .trim()

                val isShopeeWallet = combined.contains("Shopee", ignoreCase = true)
                val isQrWallet = !isShopeeWallet && isSamsungWalletQr(title, stripped)

                val walletSource = when {
                    isShopeeWallet -> "Samsung Pay (ShopeePay)"
                    isQrWallet -> {
                        if (combined.contains("Maybank", true) || combined.contains("MAE", true)) {
                            "Maybank QR"
                        } else {
                            "Samsung Wallet QR"
                        }
                    }
                    else -> "Samsung Pay (${title.ifBlank { "Card" }})"
                }

                val autoMethod = when {
                    isShopeeWallet -> ""
                    isQrWallet -> CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    else -> resolveSamsungTapCardMethod(title)
                }

                spaySentence.find(stripped)?.let {
                    return make(it.groupValues[1], it.groupValues[2], walletSource, pkg, timestamp, autoMethod)
                }
                spayMerchantFirst.find(stripped)?.let {
                    val merch = it.groupValues[1]
                        .replace("Payment completed", "", ignoreCase = true)
                        .replace("QR payment", "", ignoreCase = true)
                        .trim()
                    val fallbackLabel = if (isQrWallet) walletSource else title.ifBlank { "Samsung Wallet" }
                    return make(
                        raw = it.groupValues[2],
                        merchant = merch.ifBlank { fallbackLabel },
                        source = walletSource,
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = autoMethod
                    )
                }
                spayAmountFirst.find(stripped)?.let {
                    val fallbackLabel = if (isQrWallet) walletSource else title.ifBlank { "Samsung Wallet" }
                    val merch = it.groupValues[2].ifBlank { fallbackLabel }
                    return make(it.groupValues[1], merch, walletSource, pkg, timestamp, autoMethod)
                }
                null
            }

            "com.shopee.my", "com.shopeepay.my" -> {
                val isNonExpense = combined.contains("topped up", true) ||
                    combined.contains("top-up successful", true) ||
                    combined.contains("top up successful", true) ||
                    combined.contains("reload", true) ||
                    combined.contains("refund", true) ||
                    combined.contains("received RM", true) ||
                    combined.contains("money received", true) ||
                    combined.contains("to you", true) ||
                    combined.contains("unpaid", true) ||
                    combined.contains("payment failed", true) ||
                    combined.contains("declined", true) ||
                    combined.contains("bill is due", true)
                if (isNonExpense) return null

                shopeePaidTo.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "ShopeePay", pkg, timestamp)
                }
                shopeePaymentOf.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "ShopeePay", pkg, timestamp)
                }
                shopeeDeducted.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "ShopeePay", pkg, timestamp)
                }

                val explicitPayTitle = title.equals("Payment Successful", true) ||
                    title.equals("Bayaran Berjaya", true) ||
                    title.equals("ShopeePay Payment", true)
                val hasPromoSpam = combined.contains("voucher", true) ||
                    combined.contains("free shipping", true) ||
                    combined.contains("discount", true) ||
                    combined.contains("% off", true) ||
                    combined.contains("earn up to", true) ||
                    combined.contains("save up to", true) ||
                    combined.contains("min. spend", true) ||
                    combined.contains("min spend", true) ||
                    combined.contains("spin", true) ||
                    combined.contains("claim", true)
                if (explicitPayTitle && !hasPromoSpam) {
                    anyRmAmount.find(cleanText)?.let { amtMatch ->
                        val shop = Regex(
                            """\b(?:to|at|for|kepada)\s+(.+?)(?:\.\s+(?:You\b|Tap\b|View\b|Check\b|Thank\b)|\.?\s*REF:|\s+on\s+\d|$)""",
                            RegexOption.IGNORE_CASE
                        ).find(cleanText)?.groupValues?.get(1) ?: "ShopeePay Payment"
                        return make(amtMatch.groupValues[1], shop, "ShopeePay", pkg, timestamp)
                    }
                }
                null
            }

            "my.com.tngdigital.ewallet" -> {
                if (title.contains("Reminder", true) ||
                    title.contains("received money", true) ||
                    title.contains("balance is low", true) ||
                    cleanText.contains("will commence", true) ||
                    cleanText.contains("cashed in", true) ||
                    cleanText.contains("to you", true)
                ) return null

                tngToll.find(cleanText)?.let {
                    return make(it.groupValues[1], "RFID Toll", "TNG eWallet", pkg, timestamp)
                }
                tngMerchant.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "TNG eWallet", pkg, timestamp)
                }
                null
            }

            "com.justgodigital" -> {
                justGoToll.find(cleanText)?.let {
                    make(it.groupValues[1], "ANPR Toll (${it.groupValues[2]})", "JustGo", pkg, timestamp)
                }
            }

            "com.cimb.cimbocto" -> {
                cimbQr.find(cleanText)?.let {
                    return make(
                        raw = it.groupValues[1],
                        merchant = it.groupValues[2],
                        source = "CIMB OCTO QR",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    )
                }
                cimbAcct.find(cleanText)?.let {
                    val recipient = it.groupValues[2]
                    if (recipient.contains("Touch n Go", true)) return null
                    return make(
                        raw = it.groupValues[1],
                        merchant = recipient,
                        source = "CIMB OCTO Transfer",
                        pkg = pkg,
                        ts = timestamp,
                        paymentMethod = CardAccountsRegistry.SAVINGS_QR_ACCOUNT
                    )
                }
                null
            }

            "com.google.android.apps.messaging" -> {
                smsBill.find(cleanText)?.let {
                    make(it.groupValues[2], "${it.groupValues[1]} Bill", "SMS Receipt", pkg, timestamp)
                }
            }

            else -> null
        }
    }

    private fun make(
        raw: String,
        merchant: String,
        source: String,
        pkg: String,
        ts: Long,
        paymentMethod: String = ""
    ): Expense? {
        val amount = raw.replace(",", "").toDoubleOrNull() ?: return null
        val cleanMerchant = merchant
            .replace(Regex("""\*+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '-', ':')
            .ifBlank { source }
        val category = suggestCategory(cleanMerchant, source)
        return Expense(
            amount = amount,
            merchant = cleanMerchant,
            source = source,
            pkg = pkg,
            timestamp = ts,
            category = category,
            paymentMethod = paymentMethod
        )
    }
}
