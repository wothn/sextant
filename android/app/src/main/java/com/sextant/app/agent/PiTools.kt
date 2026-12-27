package com.sextant.app.agent

import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.json.*

internal abstract class PiTool<T>(
  private val serializer: KSerializer<T>,
  val name: String,
  private val description: String,
) {
  abstract suspend fun execute(args: T): String
  suspend fun invoke(args: JsonObject) = execute(Json.decodeFromJsonElement(serializer, args))
  fun declaration() = buildJsonObject {
    put("name", name)
    put("description", description)
    put("parameters", serializer.descriptor.schema())
  }
}

internal class PiTools(build: PiTools.() -> Unit) {
  private val tools = linkedMapOf<String, PiTool<*>>()
  fun tool(value: PiTool<*>) { check(tools.put(value.name, value) == null) }
  init { build() }
  val declarations = tools.values.map { it.declaration() }
  suspend fun execute(name: String, args: JsonObject) = tools.getValue(name).invoke(args)
}

// One schema for the provider and Pi. Kotlin deserializes again at the native boundary.
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal fun SerialDescriptor.schema(): JsonObject = buildJsonObject {
  val descriptor = this@schema
  val indices = 0 until descriptor.elementsCount
  when {
    descriptor.serialName.removeSuffix("?") == "kotlinx.serialization.json.JsonObject" -> put("type", "object")
    descriptor.serialName.removeSuffix("?") == "kotlinx.serialization.json.JsonElement" -> Unit
    descriptor.kind == StructureKind.CLASS -> {
      put("type", "object")
      put("additionalProperties", false)
      putJsonObject("properties") {
        indices.forEach { i -> put(descriptor.getElementName(i), descriptor.getElementDescriptor(i).schema()) }
      }
      putJsonArray("required") {
        indices.filterNot(descriptor::isElementOptional).forEach { add(descriptor.getElementName(it)) }
      }
    }
    descriptor.kind == StructureKind.LIST -> {
      put("type", "array")
      put("items", descriptor.getElementDescriptor(0).schema())
    }
    descriptor.kind == SerialKind.ENUM -> {
      put("type", "string")
      putJsonArray("enum") { indices.forEach { add(descriptor.getElementName(it)) } }
    }
    else -> put("type", when (descriptor.kind) {
      PrimitiveKind.STRING -> "string"
      PrimitiveKind.LONG, PrimitiveKind.INT -> "integer"
      PrimitiveKind.BOOLEAN -> "boolean"
      PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> "number"
      else -> error("未支持的工具参数类型 ${descriptor.serialName}")
    })
  }
}
