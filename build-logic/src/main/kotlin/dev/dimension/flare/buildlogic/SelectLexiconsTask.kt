package dev.dimension.flare.buildlogic

import groovy.json.JsonGenerator
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.util.zip.ZipFile

@CacheableTask
abstract class SelectLexiconsTask : DefaultTask() {
    @get:Classpath
    abstract val schemaArchives: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val rootsFile: RegularFileProperty

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val pruningConfigFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun selectSchemas() {
        val schemas = schemaArchives.files.flatMap { archive ->
            ZipFile(archive).use { zip ->
                zip.entries().asSequence()
                    .filter { !it.isDirectory && it.name.endsWith(".json") }
                    .map { entry -> zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() } }
                    .toList()
            }
        }
        val roots = parseLexiconRoots(rootsFile.get().asFile.readLines(Charsets.UTF_8))
        val pruning = pruningConfigFile.orNull?.asFile?.let { file ->
            parseLexiconPruningConfig(file.readText(Charsets.UTF_8))
        } ?: LexiconPruningConfig()
        val result = selectLexiconSchemasWithStats(schemas, roots, pruning)
        val output = outputDirectory.get().asFile
        output.deleteRecursively()
        output.mkdirs()
        result.schemas.forEach { (id, schema) -> output.resolve("$id.json").writeText(schema, Charsets.UTF_8) }
        logger.lifecycle(
            "Selected ${result.schemas.size} of ${schemas.size} Bluesky lexicons " +
                "(${result.selectedDefCount} of ${result.totalDefCount} definitions)",
        )
    }
}

internal data class LexiconPruningConfig(
    val omitProperties: Map<String, List<String>> = emptyMap(),
    val keepUnionRefs: Map<String, List<String>> = emptyMap(),
    val replaceWithUnknown: List<String> = emptyList(),
    val replaceWithUnknownArray: List<String> = emptyList(),
)

internal data class SelectedLexiconsResult(
    val schemas: Map<String, String>,
    val selectedDefCount: Int,
    val totalDefCount: Int,
)

private val INLINE_COMMENT_REGEX = Regex("\\s+#.*$")
private val LEXICON_ID_REGEX = Regex("[a-zA-Z0-9.-]+")
private val JSON_GENERATOR: JsonGenerator = JsonGenerator.Options().disableUnicodeEscaping().build()

internal fun parseLexiconRoots(lines: List<String>): List<String> =
    lines.mapNotNull { raw ->
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("#")) {
            null
        } else {
            trimmed.replace(INLINE_COMMENT_REGEX, "").trim().takeIf { it.isNotEmpty() }
        }
    }

internal fun parseLexiconPruningConfig(text: String): LexiconPruningConfig {
    val root = JsonSlurper().parseText(text) as? Map<*, *>
        ?: throw IllegalArgumentException("Lexicon pruning config must be a JSON object")
    val allowedKeys = setOf("omitProperties", "keepUnionRefs", "replaceWithUnknown", "replaceWithUnknownArray")
    val unknownKeys = root.keys.map { it.toString() }.filterNot { it in allowedKeys }
    require(unknownKeys.isEmpty()) { "Unknown lexicon pruning config keys: $unknownKeys" }

    val omitProperties = parseStringListMap(root["omitProperties"], "omitProperties")
    val keepUnionRefs = parseStringListMap(root["keepUnionRefs"], "keepUnionRefs")
    val replaceWithUnknown = parseStringList(root["replaceWithUnknown"], "replaceWithUnknown")
    val replaceWithUnknownArray = parseStringList(root["replaceWithUnknownArray"], "replaceWithUnknownArray")
    return LexiconPruningConfig(
        omitProperties = omitProperties,
        keepUnionRefs = keepUnionRefs,
        replaceWithUnknown = replaceWithUnknown,
        replaceWithUnknownArray = replaceWithUnknownArray,
    )
}

private fun parseStringListMap(value: Any?, fieldName: String): Map<String, List<String>> {
    if (value == null) return emptyMap()
    val map = value as? Map<*, *>
        ?: throw IllegalArgumentException("'$fieldName' must be a JSON object")
    return buildMap {
        map.forEach { (k, v) ->
            val key = k as? String ?: throw IllegalArgumentException("Keys in '$fieldName' must be strings")
            put(key, parseStringList(v, "$fieldName[$key]"))
        }
    }
}

private fun parseStringList(value: Any?, fieldName: String): List<String> {
    if (value == null) return emptyList()
    val list = value as? List<*>
        ?: throw IllegalArgumentException("'$fieldName' must be a JSON array")
    return list.map { item ->
        item as? String ?: throw IllegalArgumentException("Items in '$fieldName' must be strings")
    }
}

internal fun selectLexiconSchemas(
    schemas: List<String>,
    roots: List<String>,
    pruning: LexiconPruningConfig = LexiconPruningConfig(),
): Map<String, String> = selectLexiconSchemasWithStats(schemas, roots, pruning).schemas

internal fun selectLexiconSchemasWithStats(
    schemas: List<String>,
    roots: List<String>,
    pruning: LexiconPruningConfig = LexiconPruningConfig(),
): SelectedLexiconsResult {
    val documents = linkedMapOf<String, MutableMap<String, Any?>>()
    var totalDefCount = 0
    schemas.forEach { text ->
        @Suppress("UNCHECKED_CAST")
        val parsed = deepCopyJson(JsonSlurper().parseText(text)) as? MutableMap<String, Any?>
            ?: throw IllegalArgumentException("Lexicon document must be a JSON object")
        val id = parsed["id"] as? String
            ?: throw IllegalArgumentException("Lexicon document missing string 'id'")
        require(id.matches(LEXICON_ID_REGEX)) { "Invalid lexicon ID: $id" }
        require(id !in documents) { "Duplicate lexicon IDs: $id" }
        val defs = parsed.defsMap(id)
        totalDefCount += defs.size
        documents[id] = parsed
    }
    require(roots.isNotEmpty()) { "At least one root lexicon is required" }

    applyPruningRules(documents, pruning)

    val selectedDefs = linkedMapOf<String, LinkedHashSet<String>>()
    val pending = ArrayDeque<Pair<String, String>>()
    roots.forEach { rawRoot ->
        val (nsid, defName) = splitDefRef(rawRoot)
        val doc = requireNotNull(documents[nsid]) { "Missing lexicon: $nsid" }
        require(defName in doc.defsMap(nsid)) {
            "Missing definition $nsid#$defName requested as root"
        }
        pending.add(nsid to defName)
    }

    while (pending.isNotEmpty()) {
        val (nsid, defName) = pending.removeFirst()
        val visited = selectedDefs.getOrPut(nsid) { linkedSetOf() }
        if (!visited.add(defName)) continue
        val doc = requireNotNull(documents[nsid]) { "Missing lexicon: $nsid" }
        val defValue = requireNotNull(doc.defsMap(nsid)[defName]) {
            "Missing definition $nsid#$defName"
        }
        lexiconReferences(defValue).forEach { reference ->
            val targetNsid = reference.substringBefore('#').ifEmpty { nsid }
            val targetDef = reference.substringAfter('#', "main")
            val targetDoc = requireNotNull(documents[targetNsid]) {
                "Missing lexicon $targetNsid referenced by $nsid#$defName"
            }
            require(targetDef in targetDoc.defsMap(targetNsid)) {
                "Missing definition $reference referenced by $nsid#$defName"
            }
            pending.add(targetNsid to targetDef)
        }
    }

    var selectedDefCount = 0
    val output = sortedMapOf<String, String>()
    selectedDefs.forEach { (nsid, keptDefNames) ->
        val doc = documents.getValue(nsid)
        val originalDefs = doc.defsMap(nsid)
        val filteredDefs = linkedMapOf<String, Any?>()
        originalDefs.forEach { (name, value) ->
            if (name in keptDefNames) {
                filteredDefs[name] = value
            }
        }
        selectedDefCount += filteredDefs.size
        val prunedDoc = linkedMapOf<String, Any?>()
        doc.forEach { (k, v) ->
            prunedDoc[k] = if (k == "defs") filteredDefs else v
        }
        output[nsid] = JSON_GENERATOR.toJson(prunedDoc)
    }

    return SelectedLexiconsResult(
        schemas = output,
        selectedDefCount = selectedDefCount,
        totalDefCount = totalDefCount,
    )
}

private fun applyPruningRules(
    documents: Map<String, MutableMap<String, Any?>>,
    pruning: LexiconPruningConfig,
) {
    pruning.omitProperties.forEach { (defKey, propPaths) ->
        val (nsid, defName) = splitDefRef(defKey)
        val defMap = requireDefMap(documents, nsid, defName, "omitProperties")
        propPaths.forEach { propPath ->
            val segments = propPath.split('.')
            require(segments.isNotEmpty() && segments.all { it.isNotEmpty() }) {
                "Invalid omitProperties path '$propPath' on $defKey"
            }
            val leafProp = segments.last()
            val container = navigateToObjectSchema(defMap, segments.dropLast(1), "$defKey:$propPath")
            val props = container.objectPropertiesMap("$defKey:$propPath")
            require(props.remove(leafProp) != null) {
                "omitProperties target '$propPath' not found on $defKey (available: ${props.keys.sorted()})"
            }
            removeStringFromList(container["required"], leafProp)
            removeStringFromList(container["nullable"], leafProp)
        }
    }

    pruning.keepUnionRefs.forEach { (targetSpec, keepRefs) ->
        require(keepRefs.isNotEmpty()) {
            "keepUnionRefs for '$targetSpec' must keep at least one ref (use replaceWithUnknown instead)"
        }
        val (defKey, pathSpec) = splitTargetSpec(targetSpec, "keepUnionRefs")
        val (nsid, defName) = splitDefRef(defKey)
        val defMap = requireDefMap(documents, nsid, defName, "keepUnionRefs")
        val unionNode = navigateToSchemaNode(defMap, pathSpec.split('.'), targetSpec)
        require(unionNode["type"] == "union") {
            "keepUnionRefs target '$targetSpec' is not a union (type=${unionNode["type"]})"
        }
        val existingRefs = (unionNode["refs"] as? List<*>)?.map { it as String }
            ?: throw IllegalArgumentException("Union '$targetSpec' has no string 'refs' array")
        val canonicalKeep = keepRefs.map { canonicalizeRef(nsid, it) }.toSet()
        val canonicalExisting = existingRefs.map { canonicalizeRef(nsid, it) }.toSet()
        val missing = canonicalKeep - canonicalExisting
        require(missing.isEmpty()) {
            "keepUnionRefs for '$targetSpec' references unknown union members: ${missing.sorted()} " +
                "(available: $existingRefs)"
        }
        val filtered = existingRefs.filterTo(mutableListOf()) { canonicalizeRef(nsid, it) in canonicalKeep }
        unionNode["refs"] = filtered
    }

    pruning.replaceWithUnknown.forEach { targetSpec ->
        replaceSchemaTarget(
            documents = documents,
            targetSpec = targetSpec,
            section = "replaceWithUnknown",
            replacementFactory = { linkedMapOf("type" to "unknown") },
        )
    }

    pruning.replaceWithUnknownArray.forEach { targetSpec ->
        replaceSchemaTarget(
            documents = documents,
            targetSpec = targetSpec,
            section = "replaceWithUnknownArray",
            replacementFactory = {
                linkedMapOf(
                    "type" to "array",
                    "items" to linkedMapOf("type" to "unknown"),
                )
            },
        )
    }
}

private fun replaceSchemaTarget(
    documents: Map<String, MutableMap<String, Any?>>,
    targetSpec: String,
    section: String,
    replacementFactory: () -> MutableMap<String, Any?>,
) {
    val (defKey, pathSpec) = splitTargetSpec(targetSpec, section)
    val (nsid, defName) = splitDefRef(defKey)
    val defMap = requireDefMap(documents, nsid, defName, section)
    val segments = pathSpec.split('.')
    val parent = navigateToSchemaNode(defMap, segments.dropLast(1), targetSpec)
    val leaf = segments.last()
    val replacement = replacementFactory()
    if (leaf == "items" && parent["type"] == "array") {
        val previous = parent["items"] as? Map<*, *>
            ?: throw IllegalArgumentException("No 'items' schema at '$targetSpec'")
        previous["description"]?.let { replacement["description"] = it }
        parent["items"] = replacement
    } else {
        val props = parent.objectPropertiesMap(targetSpec)
        val previous = props[leaf] as? Map<*, *>
            ?: throw IllegalArgumentException("$section target '$leaf' not found at '$targetSpec'")
        previous["description"]?.let { replacement["description"] = it }
        props[leaf] = replacement
    }
}

private fun splitDefRef(ref: String): Pair<String, String> {
    val nsid = ref.substringBefore('#')
    val defName = ref.substringAfter('#', "main")
    require(nsid.isNotEmpty() && defName.isNotEmpty()) { "Invalid lexicon def reference: '$ref'" }
    return nsid to defName
}

private fun splitTargetSpec(spec: String, section: String): Pair<String, String> {
    val idx = spec.indexOf(':')
    require(idx > 0 && idx < spec.lastIndex) {
        "Invalid $section target '$spec' (expected 'nsid#def:path')"
    }
    return spec.substring(0, idx) to spec.substring(idx + 1)
}

private fun canonicalizeRef(currentNsid: String, ref: String): String {
    val nsid = ref.substringBefore('#').ifEmpty { currentNsid }
    val defName = ref.substringAfter('#', "main")
    return "$nsid#$defName"
}

private fun requireDefMap(
    documents: Map<String, MutableMap<String, Any?>>,
    nsid: String,
    defName: String,
    section: String,
): MutableMap<String, Any?> {
    val doc = requireNotNull(documents[nsid]) { "$section references missing lexicon: $nsid" }
    val defObj = requireNotNull(doc.defsMap(nsid)[defName]) {
        "$section references missing definition: $nsid#$defName"
    }
    @Suppress("UNCHECKED_CAST")
    return defObj as? MutableMap<String, Any?>
        ?: throw IllegalArgumentException("Definition $nsid#$defName is not a JSON object")
}

private fun navigateToObjectSchema(
    defMap: MutableMap<String, Any?>,
    prefixSegments: List<String>,
    context: String,
): MutableMap<String, Any?> {
    if (prefixSegments.isEmpty()) {
        return when (defMap["type"]) {
            "record" -> defMap.childMap("record", context)
            else -> defMap
        }
    }
    return navigateToSchemaNode(defMap, prefixSegments, context)
}

private fun navigateToSchemaNode(
    rootDef: MutableMap<String, Any?>,
    segments: List<String>,
    context: String,
): MutableMap<String, Any?> {
    var current = rootDef
    if (segments.isEmpty()) return current
    var index = 0
    if (current["type"] == "record" && segments[0] != "record") {
        current = current.childMap("record", context)
    }
    while (index < segments.size) {
        val seg = segments[index]
        current = when {
            (seg == "input" || seg == "output") && (current["type"] == "query" || current["type"] == "procedure") -> {
                current.childMap(seg, context).childMap("schema", context)
            }
            seg == "parameters" && (current["type"] == "query" || current["type"] == "procedure") -> {
                current.childMap("parameters", context)
            }
            seg == "record" && current["type"] == "record" -> {
                current.childMap("record", context)
            }
            seg == "items" && current["type"] == "array" -> {
                current.childMap("items", context)
            }
            else -> {
                val props = current.objectPropertiesMap(context)
                @Suppress("UNCHECKED_CAST")
                props[seg] as? MutableMap<String, Any?>
                    ?: throw IllegalArgumentException(
                        "Property '$seg' not found while navigating '$context' (available: ${props.keys.sorted()})",
                    )
            }
        }
        index++
    }
    return current
}

@Suppress("UNCHECKED_CAST")
private fun MutableMap<String, Any?>.defsMap(nsid: String): MutableMap<String, Any?> =
    this["defs"] as? MutableMap<String, Any?>
        ?: throw IllegalArgumentException("Lexicon $nsid missing 'defs' object")

@Suppress("UNCHECKED_CAST")
private fun MutableMap<String, Any?>.childMap(key: String, context: String): MutableMap<String, Any?> =
    this[key] as? MutableMap<String, Any?>
        ?: throw IllegalArgumentException("Missing '$key' object while navigating '$context'")

@Suppress("UNCHECKED_CAST")
private fun MutableMap<String, Any?>.objectPropertiesMap(context: String): MutableMap<String, Any?> =
    this["properties"] as? MutableMap<String, Any?>
        ?: throw IllegalArgumentException("No 'properties' object while navigating '$context'")

@Suppress("UNCHECKED_CAST")
private fun removeStringFromList(value: Any?, target: String) {
    (value as? MutableList<Any?>)?.remove(target)
}

private fun deepCopyJson(value: Any?): Any? = when (value) {
    is Map<*, *> -> linkedMapOf<String, Any?>().apply {
        value.forEach { (k, v) -> put(k.toString(), deepCopyJson(v)) }
    }
    is List<*> -> value.mapTo(mutableListOf(), ::deepCopyJson)
    else -> value
}

private fun lexiconReferences(value: Any?): List<String> = when (value) {
    is Map<*, *> -> when (value["type"]) {
        "ref" -> listOf(value["ref"] as String)
        "union" -> (value["refs"] as List<*>).map { it as String }
        else -> value.values.flatMap(::lexiconReferences)
    }
    is List<*> -> value.flatMap(::lexiconReferences)
    else -> emptyList()
}
