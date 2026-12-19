package com.toonmaker.studio.ai.director

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * A small JSON Schema checker covering the keywords used by director-decision.schema.json
 * (type, enum, const, required, properties, additionalProperties, items, min/maxItems,
 * minimum/maximum, min/maxLength, pattern, anyOf, oneOf, \$ref to \$defs). Returns the problems found.
 */
class SchemaValidator(private val root: JsonObject) {

    fun validate(value: JsonElement): List<String> = mutableListOf<String>().also { check(root, value, "$", it) }

    private fun resolve(schema: JsonObject): JsonObject {
        val ref = (schema["\$ref"] as? JsonPrimitive)?.content ?: return schema
        var node: JsonElement = root
        for (part in ref.removePrefix("#/").split('/')) node = (node as JsonObject)[part] ?: return schema
        return node as JsonObject
    }

    private fun typeOk(type: String, v: JsonElement): Boolean = when (type) {
        "object" -> v is JsonObject
        "array" -> v is JsonArray
        "string" -> v is JsonPrimitive && v.isString
        "integer" -> v is JsonPrimitive && !v.isString && v.content.toLongOrNull() != null
        "number" -> v is JsonPrimitive && !v.isString && v.doubleOrNull != null
        "boolean" -> v is JsonPrimitive && !v.isString && v.booleanOrNull != null
        "null" -> v is JsonNull
        else -> true
    }

    private fun same(a: JsonElement, b: JsonElement): Boolean {
        if (a is JsonPrimitive && b is JsonPrimitive && !a.isString && !b.isString) {
            val x = a.doubleOrNull; val y = b.doubleOrNull
            if (x != null && y != null) return x == y
        }
        return a == b
    }

    private fun check(s0: JsonObject, v: JsonElement, path: String, errs: MutableList<String>) {
        val s = resolve(s0)
        s["anyOf"]?.let { alts ->
            val ok = (alts as JsonArray).any { alt -> mutableListOf<String>().also { check(alt as JsonObject, v, path, it) }.isEmpty() }
            if (!ok) errs += "$path matches none of the allowed shapes"
        }
        s["oneOf"]?.let { alts ->
            val n = (alts as JsonArray).count { alt -> mutableListOf<String>().also { check(alt as JsonObject, v, path, it) }.isEmpty() }
            if (n != 1) errs += "$path must match exactly one shape"
        }
        when (val t = s["type"]) {
            is JsonPrimitive -> if (!typeOk(t.content, v)) { errs += "$path is not ${t.content}"; return }
            is JsonArray -> if (t.none { typeOk(it.jsonPrimitive.content, v) }) { errs += "$path has the wrong type"; return }
            else -> {}
        }
        s["const"]?.let { if (!same(it, v)) errs += "$path must be $it" }
        s["enum"]?.let { e -> if ((e as JsonArray).none { same(it, v) }) errs += "$path = $v is not allowed" }
        if (v is JsonPrimitive && !v.isString) {
            val d = v.doubleOrNull
            if (d != null) {
                (s["minimum"] as? JsonPrimitive)?.doubleOrNull?.let { if (d < it) errs += "$path below $it" }
                (s["maximum"] as? JsonPrimitive)?.doubleOrNull?.let { if (d > it) errs += "$path above $it" }
            }
        }
        if (v is JsonPrimitive && v.isString) {
            val str = v.content
            (s["minLength"] as? JsonPrimitive)?.intOrNull?.let { if (str.codePointCount(0, str.length) < it) errs += "$path too short" }
            (s["maxLength"] as? JsonPrimitive)?.intOrNull?.let { if (str.codePointCount(0, str.length) > it) errs += "$path too long" }
            (s["pattern"] as? JsonPrimitive)?.content?.let { if (!Regex(it).containsMatchIn(str)) errs += "$path doesn't match $it" }
        }
        if (v is JsonArray) {
            (s["minItems"] as? JsonPrimitive)?.intOrNull?.let { if (v.size < it) errs += "$path needs at least $it items" }
            (s["maxItems"] as? JsonPrimitive)?.intOrNull?.let { if (v.size > it) errs += "$path allows at most $it items" }
            (s["items"] as? JsonObject)?.let { item -> v.forEachIndexed { i, e -> check(item, e, "$path[$i]", errs) } }
        }
        if (v is JsonObject) {
            (s["required"] as? JsonArray)?.forEach { r -> if (r.jsonPrimitive.content !in v) errs += "$path.${r.jsonPrimitive.content} is missing" }
            val props = s["properties"] as? JsonObject
            v.forEach { (k, e) ->
                val ps = props?.get(k) as? JsonObject
                when {
                    ps != null -> check(ps, e, "$path.$k", errs)
                    s["additionalProperties"] == JsonPrimitive(false) -> errs += "$path.$k is not allowed"
                    s["additionalProperties"] is JsonObject -> check(s["additionalProperties"] as JsonObject, e, "$path.$k", errs)
                }
            }
        }
    }
}
