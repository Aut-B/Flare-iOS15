package dev.dimension.flare.data.network.misskey.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Lightweight DTO for `POST i` and `POST i/update` profile editing.
 *
 * All optional fields are nullable/defaulted so accounts omitting server-specific
 * fields such as `pinnedPage`, `twoFactorBackupCodes`, `location`, `birthday`,
 * `avatarId`, `bannerId`, or `fields` deserialize safely.
 */
@Serializable
internal class MisskeyMeProfile(
    @SerialName(value = "id") val id: String,
    @SerialName(value = "name") val name: String? = null,
    @SerialName(value = "username") val username: String? = null,
    @SerialName(value = "host") val host: String? = null,
    @SerialName(value = "description") val description: String? = null,
    @SerialName(value = "location") val location: String? = null,
    @SerialName(value = "birthday") val birthday: String? = null,
    @SerialName(value = "avatarUrl") val avatarUrl: String? = null,
    @SerialName(value = "bannerUrl") val bannerUrl: String? = null,
    @SerialName(value = "avatarId") val avatarId: String? = null,
    @SerialName(value = "bannerId") val bannerId: String? = null,
    @SerialName(value = "fields") val fields: List<UserDetailedNotMeOnlyFieldsInner>? = null,
    @SerialName(value = "isLocked") val isLocked: Boolean? = null,
    @SerialName(value = "isBot") val isBot: Boolean? = null,
    @SerialName(value = "isCat") val isCat: Boolean? = null,
    @SerialName(value = "isExplorable") val isExplorable: Boolean? = null,
    @SerialName(value = "hideOnlineStatus") val hideOnlineStatus: Boolean? = null,
    @SerialName(value = "alwaysMarkNsfw") val alwaysMarkNsfw: Boolean? = null,
)
