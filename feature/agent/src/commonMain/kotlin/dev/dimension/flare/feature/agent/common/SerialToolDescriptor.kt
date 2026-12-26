package dev.dimension.flare.feature.agent.common

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.agents.core.tools.annotations.LLMDescription
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind

@OptIn(ExperimentalSerializationApi::class)
internal fun buildToolDescriptor(
    name: String,
    description: String,
    argsDescriptor: SerialDescriptor,
): ToolDescriptor {
    require(argsDescriptor.kind == StructureKind.CLASS || argsDescriptor.kind == StructureKind.OBJECT) {
        "Tool args descriptor must be an object/class, but was ${argsDescriptor.kind} (${argsDescriptor.serialName})"
    }
    val requiredParameters = mutableListOf<ToolParameterDescriptor>()
    val optionalParameters = mutableListOf<ToolParameterDescriptor>()
    for (index in 0 until argsDescriptor.elementsCount) {
        val parameter = argsDescriptor.toToolParameterDescriptor(index)
        if (argsDescriptor.isElementOptional(index)) {
            optionalParameters += parameter
        } else {
            requiredParameters += parameter
        }
    }
    return ToolDescriptor(
        name = name,
        description = description,
        requiredParameters = requiredParameters,
        optionalParameters = optionalParameters,
    )
}

@OptIn(ExperimentalSerializationApi::class)
private fun SerialDescriptor.toToolParameterDescriptor(index: Int): ToolParameterDescriptor =
    ToolParameterDescriptor(
        name = getElementName(index),
        description = getElementAnnotations(index).llmDescription(),
        type = getElementDescriptor(index).toToolParameterType(),
    )

@OptIn(ExperimentalSerializationApi::class)
private fun SerialDescriptor.toToolParameterType(): ToolParameterType {
    val baseType =
        when (kind) {
            PrimitiveKind.STRING,
            PrimitiveKind.CHAR,
            -> {
                ToolParameterType.String
            }

            PrimitiveKind.BYTE,
            PrimitiveKind.SHORT,
            PrimitiveKind.INT,
            PrimitiveKind.LONG,
            -> {
                ToolParameterType.Integer
            }

            PrimitiveKind.FLOAT,
            PrimitiveKind.DOUBLE,
            -> {
                ToolParameterType.Float
            }

            PrimitiveKind.BOOLEAN,
            -> {
                ToolParameterType.Boolean
            }

            SerialKind.ENUM,
            -> {
                ToolParameterType.Enum(entries = Array(elementsCount) { index -> getElementName(index) })
            }

            StructureKind.LIST,
            -> {
                ToolParameterType.List(itemsType = getElementDescriptor(0).toToolParameterType())
            }

            StructureKind.MAP,
            -> {
                ToolParameterType.Object(
                    properties = emptyList(),
                    requiredProperties = emptyList(),
                    additionalProperties = true,
                    additionalPropertiesType = getElementDescriptor(1).toToolParameterType(),
                )
            }

            StructureKind.CLASS,
            StructureKind.OBJECT,
            -> {
                toObjectParameterType()
            }

            else -> {
                error("Unsupported tool parameter descriptor kind: $kind ($serialName)")
            }
        }
    return if (isNullable) {
        ToolParameterType.AnyOf(
            types =
                arrayOf(
                    ToolParameterDescriptor(name = "", description = "", type = ToolParameterType.Null),
                    ToolParameterDescriptor(name = "", description = "", type = baseType),
                ),
        )
    } else {
        baseType
    }
}

@OptIn(ExperimentalSerializationApi::class)
private fun SerialDescriptor.toObjectParameterType(): ToolParameterType.Object {
    val properties = ArrayList<ToolParameterDescriptor>(elementsCount)
    val requiredProperties = mutableListOf<String>()
    for (index in 0 until elementsCount) {
        properties += toToolParameterDescriptor(index)
        if (!isElementOptional(index)) {
            requiredProperties += getElementName(index)
        }
    }
    return ToolParameterType.Object(
        properties = properties,
        requiredProperties = requiredProperties,
        additionalProperties = false,
        additionalPropertiesType = null,
    )
}

private fun List<Annotation>.llmDescription(): String =
    filterIsInstance<LLMDescription>()
        .firstOrNull()
        ?.value
        .orEmpty()
