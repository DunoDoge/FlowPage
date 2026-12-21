package com.dunodoge.flowpage.core.testing

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.w3c.dom.Document
import java.io.InputStream
import javax.xml.parsers.DocumentBuilderFactory

/** One versioned golden fixture declaration from fixtures/manifest.json. */
data class FixtureEntry(
    val id: String,
    val file: String,
    val kind: String,
    val version: String,
    val description: String,
    val expected: String,
)

/**
 * Loads the versioned golden fixtures from the test classpath (`fixtures/...`). Both JVM and device
 * test source sets can read these resources; no fixture content is generated at runtime.
 */
object Fixtures {

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    private fun resourceStream(path: String): InputStream =
        Fixtures::class.java.classLoader?.getResourceAsStream("fixtures/$path")
            ?: error("Missing fixture resource: fixtures/$path")

    fun readText(path: String): String = resourceStream(path).use { it.readBytes().toString(Charsets.UTF_8) }

    fun readBytes(path: String): ByteArray = resourceStream(path).use { it.readBytes() }

    fun parseJsonObject(path: String): JsonObject = json.parseToJsonElement(readText(path)).jsonObject

    fun manifest(): List<FixtureEntry> {
        val root = parseJsonObject("manifest.json")
        return root.getValue("entries").jsonArray.map { element ->
            val entry = element.jsonObject
            FixtureEntry(
                id = entry.getValue("id").jsonPrimitive.content,
                file = entry.getValue("file").jsonPrimitive.content,
                kind = entry.getValue("kind").jsonPrimitive.content,
                version = entry.getValue("version").jsonPrimitive.content,
                description = entry.getValue("description").jsonPrimitive.content,
                expected = entry.getValue("expected").jsonPrimitive.content,
            )
        }
    }

    fun parseXml(text: String): Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
        }
        return factory.newDocumentBuilder().parse(text.byteInputStream(Charsets.UTF_8))
    }
}