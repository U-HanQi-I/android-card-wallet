package com.clowly.cardwallet

internal const val MAX_NOTE_LENGTH = 2000
internal const val MAX_NAME_LENGTH = 80
internal const val MAX_CARD_NUMBER_LENGTH = 19

internal data class CardDetails(
    val name: String = "",
    val bank: String = "",
    val number: String = "",
    val expiry: String = "",
    val cvv: String = "",
    val note: String = "",
) {
    fun asEditorDraft(): CardDetails = copy(expiry = numericText(expiry))

    fun forStorage(): CardDetails = copy(expiry = formatExpiry(expiry))

    fun validationError(): CardFieldError? = when {
        expiry.isNotEmpty() && !validExpiry.matches(expiry) -> CardFieldError.Expiry
        cvv.isNotEmpty() && (cvv.length !in 3..4 || cvv.any { it !in '0'..'9' }) -> CardFieldError.Cvv
        number.length > MAX_CARD_NUMBER_LENGTH || number.any { it !in '0'..'9' } -> CardFieldError.Number
        else -> null
    }

    override fun toString(): String = "CardDetails(redacted)"
}

private val validExpiry = Regex("(0[1-9]|1[0-2])/[0-9]{2}")

internal enum class CardFieldError(val message: String) {
    Expiry("请输入有效期，格式为 MM/YY，例如 08/29。"),
    Cvv("CVV/CVC 应为 3 或 4 位数字。"),
    Number("卡号最多可填 19 位数字。"),
}

internal enum class CardSecret { Number, Cvv }

internal fun numericText(value: String): String = value.filter { it in '0'..'9' }.take(128)

internal fun formatExpiry(value: String): String {
    val clean = numericText(value)
    return if (clean.length > 2) clean.take(2) + "/" + clean.drop(2) else clean
}

internal fun maskedCardNumber(number: String): String =
    if (number.length > 4) "•••• " + number.takeLast(4) else "••••"

internal fun groupCardNumber(number: String): String = number.chunked(4).joinToString(" ")
