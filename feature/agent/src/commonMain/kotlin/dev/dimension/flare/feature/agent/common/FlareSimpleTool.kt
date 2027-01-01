package dev.dimension.flare.feature.agent.common

import ai.koog.agents.core.tools.Tool
import ai.koog.serialization.JSONObject
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.KSerializerTypeToken
import ai.koog.serialization.TypeToken
import ai.koog.serialization.annotations.InternalKoogSerializationApi
import ai.koog.serialization.kotlinx.KotlinxSerializer
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer

@OptIn(InternalKoogSerializationApi::class)
internal abstract class FlareSimpleTool<TArgs>(
    argsSerializer: KSerializer<TArgs>,
    argsType: TypeToken = KSerializerTypeToken(argsSerializer),
    name: String,
    description: String,
) : Tool<TArgs, String>(
        argsType = argsType,
        resultType = STRING_SERIALIZER_TYPE_TOKEN,
        descriptor = buildToolDescriptor(name, description, argsSerializer.descriptor),
    ) {
    private val argsSerializerTypeToken: TypeToken = KSerializerTypeToken(argsSerializer)

    override fun decodeArgs(
        rawArgs: JSONObject,
        serializer: JSONSerializer,
    ): TArgs =
        if (serializer is KotlinxSerializer) {
            serializer.decodeFromJSONElement(rawArgs, argsSerializerTypeToken)
        } else {
            super.decodeArgs(rawArgs, serializer)
        }

    override fun encodeArgs(
        args: TArgs,
        serializer: JSONSerializer,
    ): JSONObject =
        if (serializer is KotlinxSerializer) {
            serializer.encodeToJSONElement(args, argsSerializerTypeToken) as JSONObject
        } else {
            super.encodeArgs(args, serializer)
        }

    override fun encodeResultToString(
        result: String,
        serializer: JSONSerializer,
    ): String = result

    private companion object {
        val STRING_SERIALIZER_TYPE_TOKEN: TypeToken = KSerializerTypeToken(String.serializer())
    }
}
