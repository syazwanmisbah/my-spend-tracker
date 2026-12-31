package com.personal.spendtracker

object TransactionParser {
    val allowedPackages = setOf(
        "com.maybank2u.life",
        "my.com.maybank2u",
        "com.samsung.android.spay",
        "my.com.tngdigital.ewallet",
        "com.cimb.cimbocto",
        "com.justgodigital",
        "com.google.android.apps.messaging"
    )

    private val rxOpts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

    // Maybank / MAE patterns (SnappySpend log + live Scan & Pay / hawker DuitNow QR variants)
    private val maeCard = Regex(
        """You(?:'ve|’ve|\s+have)\s+(?:just\s+)?spent\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+at\s+(.+?)(?:\s+with\s+your\b.*|$)""",
        rxOpts
    )
    private val maeScanPay = Regex(
        """Successful\s+payment\s+of\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)(?:\.?\s*REF:.*|$)""",
        rxOpts
    )
    private val maePaidVariant = Regex(
        """(?:M2U:\s*)?(?:You(?:'ve|’ve|\s+have)\s+(?:successfully\s+|just\s+)?paid|Payment\s+(?:made\s+)?(?:of\s+)?)\s*(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)(?:\.?\s*REF:.*|\s+on\s+\d.*|\s+is\s+successful.*|$)""",
        rxOpts
    )
    private val maeTransferVariant = Regex(
        """(?:You(?:'ve|’ve|\s+have)\s+(?:successfully\s+|just\s+)?transferred|(?:Successful|DuitNow)\s+transfer\s+of)\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)(?:\s+account\s+ending\b.*|\.?\s*REF:.*|$)""",
        rxOpts
    )
    private val anyRmAmount = Regex("""(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)

    // Samsung Wallet NFC card taps
    private val spayCard = Regex("""^(.+?)\s+MYR\s*([\d,]+(?:\.\d{1,2})?)$""", RegexOption.IGNORE_CASE)

    // Touch 'n Go eWallet
    private val tngToll = Regex(
        """(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+was\s+deducted\s+via\s+RFID(?:\s+for\s+toll\s+payment)?""",
        rxOpts
    )
    private val tngMerchant = Regex(
        """(?:payment\s+of|paid)\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+(?:to|at)\s+(.+?)(?:\s+on\s+\d.*|\.?\s*REF:.*|$)""",
        rxOpts
    )

    // JustGo ANPR Toll
    private val justGoToll = Regex(
        """(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+charged\s+at\s+(.+?)\s+on\s+\d{1,2}[-/\s]""",
        rxOpts
    )

    // CIMB OCTO
    private val cimbQr = Regex(
        """Successful\s+DuitNow\s+QR\s+for\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)\s+on\s+\d{1,2}[-/\s]""",
        rxOpts
    )
    private val cimbAcct = Regex(
        """DuitNow\s+to\s+Acct\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)\s+to\s+(.+?)\s+on\s+\d{1,2}[-/\s]""",
        rxOpts
    )

    // Google Messages RM0 bill receipts (e.g. Unifi)
    private val smsBill = Regex(
        """RM0(?:\.00)?\s+([A-Za-z0-9]+):\s+Thank\s+you\s+for\s+your\s+payment\s+of\s+(?:RM|MYR)\s*([\d,]+(?:\.\d{1,2})?)""",
        rxOpts
    )

    fun isBlindSamsungQr(pkg: String, text: String): Boolean {
        return pkg == "com.samsung.android.spay" &&
            text.contains("Payment completed", ignoreCase = true) &&
            !text.contains("MYR", ignoreCase = true)
    }

    fun parse(pkg: String, title: String, text: String, timestamp: Long): Expense? {
        if (pkg !in allowedPackages || text.isBlank()) return null

        val cleanText = text.replace("\n", " ").replace(Regex("""\s+"""), " ").trim()

        return when (pkg) {
            "com.maybank2u.life", "my.com.maybank2u" -> {
                if (cleanText.contains("topped up", true) ||
                    cleanText.contains("received", true) ||
                    cleanText.contains("credited", true) ||
                    cleanText.contains("to you", true) ||
                    title.contains("rewards are back", true)
                ) return null

                maeCard.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "Maybank Card", pkg, timestamp)
                }
                maeScanPay.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "MAE Scan & Pay", pkg, timestamp)
                }
                maePaidVariant.find(cleanText)?.let {
                    return make(it.groupValues[1], it.groupValues[2], "MAE Scan & Pay", pkg, timestamp)
                }
                maeTransferVariant.find(cleanText)?.let {
                    val recipient = it.groupValues[2]
                    if (recipient.contains("Touch n Go", true)) return null
                    return make(it.groupValues[1], recipient, "MAE QR / Transfer", pkg, timestamp)
                }

                // Fallback if MAE changes Scan & Pay / Payment made phrasing
                val isPaymentAlert = title.contains("Scan", true) ||
                    title.contains("QR", true) ||
                    title.contains("Payment", true) ||
                    cleanText.contains("payment made", true) ||
                    cleanText.contains("successful payment", true)
                if (isPaymentAlert) {
                    anyRmAmount.find(cleanText)?.let { amtMatch ->
                        val fallbackShop = Regex("""\b(?:to|at)\s+(.+?)(?:\.?\s*REF:|\.\s|$)""", RegexOption.IGNORE_CASE)
                            .find(cleanText)?.groupValues?.get(1) ?: "MAE QR Payment"
                        return make(amtMatch.groupValues[1], fallbackShop, "MAE Scan & Pay", pkg, timestamp)
                    }
                }
                null
            }

            "com.samsung.android.spay" -> {
                if (title.contains("Promo", true) ||
                    title.contains("Convenient", true) ||
                    cleanText.contains("Tap for details", true)
                ) return null
                spayCard.find(cleanText)?.let {
                    make(it.groupValues[2], it.groupValues[1], "Samsung Pay ($title)", pkg, timestamp)
                }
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
                    return make(it.groupValues[1], it.groupValues[2], "CIMB OCTO QR", pkg, timestamp)
                }
                cimbAcct.find(cleanText)?.let {
                    val recipient = it.groupValues[2]
                    if (recipient.contains("Touch n Go", true)) return null
                    return make(it.groupValues[1], recipient, "CIMB OCTO Transfer", pkg, timestamp)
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

    private fun make(raw: String, merchant: String, source: String, pkg: String, ts: Long): Expense? {
        val amount = raw.replace(",", "").toDoubleOrNull() ?: return null
        val cleanMerchant = merchant
            .replace(Regex("""\*+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim(' ', '.', '-', ':')
            .ifBlank { source }
        return Expense(amount = amount, merchant = cleanMerchant, source = source, pkg = pkg, timestamp = ts)
    }
}
