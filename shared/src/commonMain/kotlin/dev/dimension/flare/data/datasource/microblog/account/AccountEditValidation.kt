package dev.dimension.flare.data.datasource.microblog.account

import androidx.compose.runtime.Immutable
import dev.dimension.flare.common.ShareUrlPolicy
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlin.native.HiddenFromObjC

@Immutable
public sealed interface AccountEditValidationError {
    @Immutable
    public data object Required : AccountEditValidationError

    @Immutable
    public data class TooLong(
        public val maxLength: Int,
    ) : AccountEditValidationError

    @Immutable
    public data object InvalidUrl : AccountEditValidationError

    @Immutable
    public data object InvalidDate : AccountEditValidationError
}

@HiddenFromObjC
public object AccountEditValidation {
    private val dateRegex = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

    public fun validateDateYyyyMmDd(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        val match = dateRegex.matchEntire(trimmed) ?: return false
        val year = match.groupValues[1].toInt()
        val month = match.groupValues[2].toInt()
        val day = match.groupValues[3].toInt()
        if (year < 1 || month !in 1..12) return false
        val maxDay =
            when (month) {
                1, 3, 5, 7, 8, 10, 12 -> 31
                4, 6, 9, 11 -> 30
                2 -> if (isLeapYear(year)) 29 else 28
                else -> return false
            }
        return day in 1..maxDay
    }

    public fun validateHttpUrl(value: String): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return true
        return ShareUrlPolicy.normalize(trimmed) != null
    }

    public fun validateImageUrl(
        value: String,
        requireHttps: Boolean,
    ): Boolean {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return false
        val normalized = ShareUrlPolicy.normalize(trimmed) ?: return false
        if (!requireHttps) return true
        if (normalized.length > MAX_IMAGE_URL_LENGTH) return false
        val parsed = runCatching { Url(normalized) }.getOrNull() ?: return false
        return parsed.protocol == URLProtocol.HTTPS &&
            parsed.host.isNotBlank() &&
            parsed.user == null &&
            parsed.password == null &&
            parsed.fragment.isEmpty()
    }

    private const val MAX_IMAGE_URL_LENGTH = 8_192

    public fun validateTextSlot(
        slot: ProfileTextSlot,
        value: String,
    ): AccountEditValidationError? {
        if (!slot.allowBlank && value.isBlank()) {
            return AccountEditValidationError.Required
        }
        val maxLength = slot.maxLength
        if (maxLength != null && value.countTextLength(slot.lengthMode) > maxLength) {
            return AccountEditValidationError.TooLong(maxLength)
        }
        return null
    }

    public fun validateField(
        field: AccountEditField,
        value: AccountEditFieldValue,
    ): AccountEditValidationError? =
        when (field) {
            is AccountEditField.Text -> {
                if (value !is AccountEditFieldValue.Text) {
                    null
                } else {
                    val text = value.value
                    val maxLength = field.maxLength
                    when {
                        maxLength != null && text.countTextLength(field.lengthMode) > maxLength ->
                            AccountEditValidationError.TooLong(maxLength)
                        field.inputKind == AccountEditField.Text.InputKind.Url && !validateHttpUrl(text) ->
                            AccountEditValidationError.InvalidUrl
                        field.inputKind == AccountEditField.Text.InputKind.Date && !validateDateYyyyMmDd(text) ->
                            AccountEditValidationError.InvalidDate
                        else -> null
                    }
                }
            }

            is AccountEditField.Toggle -> null

            is AccountEditField.KeyValueList -> {
                if (value !is AccountEditFieldValue.KeyValueList) {
                    null
                } else if (value.items.size > field.maxItems) {
                    AccountEditValidationError.TooLong(field.maxItems)
                } else {
                    validateKeyValueEntries(field, value.items)
                }
            }

            is AccountEditField.SingleSelect -> {
                if (value is AccountEditFieldValue.SingleSelect && !field.allowNone && value.selectedId == null) {
                    AccountEditValidationError.Required
                } else {
                    null
                }
            }
        }

    private fun validateKeyValueEntries(
        field: AccountEditField.KeyValueList,
        items: List<AccountEditField.KeyValueList.Entry>,
    ): AccountEditValidationError? {
        val maxKeyLength = field.maxKeyLength
        val maxValueLength = field.maxValueLength
        for (entry in items) {
            if (maxKeyLength != null && entry.key.countTextLength(TextLengthMode.CodePoints) > maxKeyLength) {
                return AccountEditValidationError.TooLong(maxKeyLength)
            }
            if (maxValueLength != null && entry.value.countTextLength(TextLengthMode.CodePoints) > maxValueLength) {
                return AccountEditValidationError.TooLong(maxValueLength)
            }
        }
        return null
    }

    private fun isLeapYear(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)
}
