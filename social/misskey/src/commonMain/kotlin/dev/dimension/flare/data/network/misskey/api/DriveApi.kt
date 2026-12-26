package dev.dimension.flare.data.network.misskey.api

import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.Multipart
import de.jensklingenberg.ktorfit.http.POST
import dev.dimension.flare.data.network.misskey.api.model.DriveFile
import io.ktor.client.request.forms.MultiPartFormDataContent

internal interface DriveApi {
    @Multipart
    @POST("drive/files/create")
    suspend fun driveFilesCreate(
        @Body map: MultiPartFormDataContent,
    ): DriveFile
}
