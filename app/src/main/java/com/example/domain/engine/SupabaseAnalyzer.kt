package com.example.domain.engine

import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.PostgRestFilter
import com.example.domain.model.SupabaseEndpoint
import java.net.URLDecoder

/**
 * REA v7.2.0 Supabase SDK & PostgREST Endpoint / Filter Analyzer.
 * Recognizes Supabase endpoints, extracts & replays captured PostgREST filters,
 * infers observed value types constrained by provenance, and builds replayable curl & Kotlin code.
 */
object SupabaseAnalyzer {

    private val SUPABASE_URL_REGEX = Regex("""https?://[A-Za-z0-9\-._:]+\.supabase\.(?:co|in|red)(?:/[^\s"'<>)]*)?""")
    private val REST_V1_REGEX = Regex("""https?://[A-Za-z0-9\-._:]+/(?:rest/v1|auth/v1|storage/v1|functions/v1|realtime/v1)(?:/[^\s"'<>)]*)?""")
    private val SDK_CALL_REGEX = Regex("""supabase\s*\.\s*(from|rpc)\s*\(\s*['"]([A-Za-z0-9_.\-]+)['"]\s*\)(?:[^\n;]{0,200})""")
    private val SDK_CHAIN_FILTER = Regex("""\.(eq|neq|gt|gte|lt|lte|like|ilike|is|in|select|order|limit)\s*\(\s*([^)]*)\)""")

    private val POSTGREST_OPS = listOf("eq", "neq", "gt", "gte", "lt", "lte", "like", "ilike", "is", "in", "cs", "cd", "fts", "plfts", "phfts", "wfts")

    fun analyze(input: String): List<SupabaseEndpoint> {
        val endpoints = mutableListOf<SupabaseEndpoint>()
        val seen = HashSet<String>()

        // 1. Direct URLs (supabase.co or /rest/v1, /rpc, etc.)
        val matchedUrls = (SUPABASE_URL_REGEX.findAll(input).map { it.value } +
            REST_V1_REGEX.findAll(input).map { it.value })
            .distinct()

        for (rawUrl in matchedUrls) {
            if (!seen.add(rawUrl)) continue
            endpoints.add(parseUrlEndpoint(rawUrl))
        }

        // 2. Supabase JS/TS SDK calls (.from('table').select('*').eq('col', val))
        SDK_CALL_REGEX.findAll(input).forEach { match ->
            val callType = match.groupValues[1]
            val target = match.groupValues[2]
            val snippet = match.value
            val key = "sdk:$callType:$target:${snippet.hashCode()}"
            if (!seen.add(key)) return@forEach

            val filters = mutableListOf<PostgRestFilter>()
            var selectCols = listOf("*")
            var orderClause: String? = null
            var limit: Int? = null

            SDK_CHAIN_FILTER.findAll(snippet).forEach { fMatch ->
                val op = fMatch.groupValues[1]
                val rawArgs = fMatch.groupValues[2].trim()
                val parts = rawArgs.split(",").map { it.trim().trim('"', '\'') }
                when (op) {
                    "select" -> if (parts.isNotEmpty() && parts[0].isNotBlank()) {
                        selectCols = parts[0].split(",").map { it.trim() }
                    }
                    "order" -> orderClause = parts.getOrNull(0)
                    "limit" -> limit = parts.getOrNull(0)?.toIntOrNull()
                    else -> {
                        val col = parts.getOrNull(0).orEmpty()
                        val value = parts.getOrNull(1).orEmpty()
                        if (col.isNotBlank()) {
                            filters.add(PostgRestFilter(col, op, value, inferValueType(value)))
                        }
                    }
                }
            }

            val resourcePath = if (callType == "rpc") "/rest/v1/rpc/$target" else "/rest/v1/$target"
            val queryParts = buildList {
                add("select=${selectCols.joinToString(",")}")
                filters.forEach { add("${it.column}=${it.operator}.${it.rawValue}") }
                orderClause?.let { add("order=$it") }
                limit?.let { add("limit=$it") }
            }
            val fullUrl = "https://<project>.supabase.co$resourcePath?${queryParts.joinToString("&")}"
            val curl = """curl -X ${if (callType == "rpc") "POST" else "GET"} "$fullUrl" -H "apikey: <ANON_KEY>" -H "Authorization: Bearer <TOKEN>""""
            val kotlinSnippet = """
                // Replay synthesized from SDK provenance
                val response = client.get("$fullUrl") {
                    header("apikey", supabaseAnonKey)
                    header("Authorization", "Bearer ${'$'}accessToken")
                }
            """.trimIndent()

            endpoints.add(
                SupabaseEndpoint(
                    projectUrl = "https://<project>.supabase.co",
                    resourcePath = resourcePath,
                    resourceKind = if (callType == "rpc") "rpc" else "rest/table",
                    method = if (callType == "rpc") "POST" else "GET",
                    filters = filters,
                    selectedColumns = selectCols,
                    orderClause = orderClause,
                    limit = limit,
                    provenance = "Client SDK call: supabase.$callType(\"$target\")",
                    confidence = EvidenceConfidence.DERIVED,
                    replayCurl = curl,
                    replayKotlin = kotlinSnippet,
                    synthesizedShape = buildSynthesizedShape(target, selectCols, filters)
                )
            )
        }

        return endpoints
    }

    private fun parseUrlEndpoint(rawUrl: String): SupabaseEndpoint {
        val basePart = rawUrl.substringBefore("?")
        val queryPart = if ("?" in rawUrl) rawUrl.substringAfter("?") else ""
        val hostEnd = basePart.indexOf('/', startIndex = 8)
        val projectUrl = if (hostEnd > 0) basePart.substring(0, hostEnd) else basePart
        val path = if (hostEnd > 0) basePart.substring(hostEnd) else "/"

        val kind = when {
            path.contains("/rest/v1/rpc/") -> "rpc"
            path.contains("/rest/v1/") -> "rest/table"
            path.contains("/auth/v1/") -> "auth"
            path.contains("/storage/v1/") -> "storage"
            path.contains("/functions/v1/") -> "functions"
            path.contains("/realtime/v1/") -> "realtime"
            else -> "supabase"
        }

        val filters = mutableListOf<PostgRestFilter>()
        var selectCols = emptyList<String>()
        var orderClause: String? = null
        var limit: Int? = null

        if (queryPart.isNotBlank()) {
            queryPart.split("&").forEach { pair ->
                if ("=" !in pair) return@forEach
                val key = decodeSafe(pair.substringBefore("="))
                val value = decodeSafe(pair.substringAfter("="))
                when (key) {
                    "select" -> selectCols = value.split(",").map { it.trim() }.filter { it.isNotBlank() }
                    "order" -> orderClause = value
                    "limit" -> limit = value.toIntOrNull()
                    else -> {
                        val dotIdx = value.indexOf('.')
                        val maybeOp = if (dotIdx > 0) value.substring(0, dotIdx) else ""
                        if (maybeOp in POSTGREST_OPS) {
                            val rawVal = value.substring(dotIdx + 1)
                            filters.add(PostgRestFilter(key, maybeOp, rawVal, inferValueType(rawVal)))
                        } else {
                            filters.add(PostgRestFilter(key, "raw", value, inferValueType(value)))
                        }
                    }
                }
            }
        }

        val curl = """curl -X ${if (kind == "rpc") "POST" else "GET"} "$rawUrl" -H "apikey: <ANON_KEY>""""
        val kotlinSnippet = """
            val response = client.get("$rawUrl") {
                header("apikey", supabaseAnonKey)
            }
        """.trimIndent()
        val tableName = path.substringAfterLast('/').ifBlank { "resource" }

        return SupabaseEndpoint(
            projectUrl = projectUrl,
            resourcePath = path,
            resourceKind = kind,
            method = if (kind == "rpc") "POST" else "GET",
            filters = filters,
            selectedColumns = selectCols,
            orderClause = orderClause,
            limit = limit,
            provenance = "Direct URL capture: $projectUrl",
            confidence = EvidenceConfidence.VERIFIED,
            replayCurl = curl,
            replayKotlin = kotlinSnippet,
            synthesizedShape = buildSynthesizedShape(tableName, selectCols, filters)
        )
    }

    private fun inferValueType(raw: String): String {
        val v = raw.trim()
        return when {
            v.equals("true", true) || v.equals("false", true) -> "boolean"
            v.equals("null", true) -> "null"
            v.toLongOrNull() != null -> "integer"
            v.toDoubleOrNull() != null -> "number"
            v.matches(Regex("""^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$""")) -> "uuid"
            v.matches(Regex("""^\d{4}-\d{2}-\d{2}.*""")) -> "timestamp/date"
            v.startsWith("(") && v.endsWith(")") -> "array/in-list"
            else -> "string"
        }
    }

    private fun buildSynthesizedShape(
        table: String,
        cols: List<String>,
        filters: List<PostgRestFilter>
    ): String {
        val fields = LinkedHashMap<String, String>()
        cols.filter { it != "*" }.forEach { fields[it] = "unknown (observed in select)" }
        filters.forEach { fields[it.column] = it.inferredType }
        if (fields.isEmpty()) {
            return "// $table: no column types constrained yet (broad select=*)"
        }
        val body = fields.entries.joinToString(",\n") { (k, v) -> "  \"$k\": \"$v\"" }
        return "{\n$body\n}"
    }

    private fun decodeSafe(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }
}
