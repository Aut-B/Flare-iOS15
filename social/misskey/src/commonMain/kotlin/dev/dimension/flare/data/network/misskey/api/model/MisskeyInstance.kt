package dev.dimension.flare.data.network.misskey.api.model

import kotlinx.serialization.Serializable

@Serializable
internal class MisskeyInstance(
    val instancesInfos: List<InstancesInfo>,
)

@Serializable
internal class InstancesInfo(
    val url: String,
    val meta: Meta200Response? = null,
    val nodeinfo: Nodeinfo? = null,
    val stats: InstancesInfoStats? = null,
    val name: String,
    val description: String? = null,
)

@Serializable
internal class Nodeinfo(
    val usage: Usage? = null,
)

@Serializable
internal class Usage(
    val users: Users? = null,
)

@Serializable
internal class Users(
    val total: Long? = null,
)

@Serializable
internal class InstancesInfoStats(
    val usersCount: Long? = null,
)
