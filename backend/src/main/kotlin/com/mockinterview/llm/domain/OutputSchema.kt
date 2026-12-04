package com.mockinterview.llm.domain

import tools.jackson.databind.JsonNode

/**
 * LLM 출력 스키마 (REQ-LLM-03). 하나의 정의에서 두 가지를 만든다.
 *
 * 1. [toJsonSchema]: 공급자의 구조화된 출력(`output_config.format`)에 보낼 JSON 스키마.
 *    구조화된 출력은 숫자 범위, 문자열 길이, 배열 길이 제약을 지원하지 않으므로 그 제약은 설명(description)으로만 전달한다.
 * 2. [validate]: 받은 출력을 우리 코드에서 다시 검증한다. 위 제약까지 모두 강제한다.
 *    가짜 LLM, 공급자 버그, 폴백 모델의 출력도 같은 기준으로 거른다.
 *
 * 검증은 엄격하다: 문자열 "4"나 3.5는 정수가 아니고, 정의되지 않은 필드가 있으면 거부한다.
 */
sealed interface OutputSchema {
    fun toJsonSchema(): Map<String, Any?>

    /** 위반 목록을 돌려준다. 비어 있으면 통과. */
    fun validate(node: JsonNode?, path: String = "$"): List<String>

    /** 객체. [optional]에 든 필드는 없어도 된다(있으면 검증한다). 나머지는 모두 필수 */
    data class Obj(
        val properties: Map<String, OutputSchema>,
        val description: String? = null,
        val optional: Set<String> = emptySet(),
    ) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "object")
            description?.let { put("description", it) }
            put("properties", properties.mapValues { it.value.toJsonSchema() })
            put("required", properties.keys.filter { it !in optional })
            put("additionalProperties", false)
        }

        override fun validate(node: JsonNode?, path: String): List<String> {
            if (node == null || !node.isObject) return listOf("$path: 객체여야 합니다")
            val errors = mutableListOf<String>()
            val names = node.propertyNames().toSet()
            (names - properties.keys).forEach { errors += "$path.$it: 정의되지 않은 필드입니다" }
            properties.forEach { (name, schema) ->
                if (name !in names) {
                    if (name !in optional) errors += "$path.$name: 필수 필드가 없습니다"
                }
                else errors += schema.validate(node.get(name), "$path.$name")
            }
            return errors
        }
    }

    data class Arr(
        val items: OutputSchema,
        val minItems: Int = 0,
        val maxItems: Int = Int.MAX_VALUE,
        val description: String? = null,
    ) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "array")
            put("description", describe(description, "항목 ${minItems}–${maxItems}개"))
            put("items", items.toJsonSchema())
        }

        override fun validate(node: JsonNode?, path: String): List<String> {
            if (node == null || !node.isArray) return listOf("$path: 배열이어야 합니다")
            val errors = mutableListOf<String>()
            if (node.size() < minItems || node.size() > maxItems) {
                errors += "$path: 항목 수 ${node.size()}개가 허용 범위 ${minItems}–${maxItems}를 벗어났습니다"
            }
            node.forEachIndexed { i, item -> errors += items.validate(item, "$path[$i]") }
            return errors
        }
    }

    data class Str(
        val minLength: Int = 1,
        val maxLength: Int = Int.MAX_VALUE,
        val description: String? = null,
    ) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "string")
            put("description", describe(description, "${minLength}–${maxLength}자"))
        }

        override fun validate(node: JsonNode?, path: String): List<String> {
            if (node == null || !node.isString) return listOf("$path: 문자열이어야 합니다")
            val length = node.stringValue().trim().length
            return if (length < minLength || length > maxLength) {
                listOf("$path: 길이 ${length}자가 허용 범위 ${minLength}–${maxLength}를 벗어났습니다")
            } else emptyList()
        }
    }

    /** 참, 거짓만 허용한다. "true", 1은 거부. */
    data class Bool(val description: String? = null) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "boolean")
            description?.let { put("description", it) }
        }

        override fun validate(node: JsonNode?, path: String): List<String> =
            if (node == null || !node.isBoolean) listOf("$path: 참이나 거짓이어야 합니다") else emptyList()
    }

    /** 정해진 문자열 중 하나만 허용한다 (대소문자 구분). */
    data class Enum(val values: List<String>, val description: String? = null) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "string")
            put("enum", this@Enum.values)
            description?.let { put("description", it) }
        }

        override fun validate(node: JsonNode?, path: String): List<String> =
            if (node == null || !node.isString || node.stringValue() !in values) {
                listOf("$path: ${values.joinToString(", ")} 중 하나여야 합니다")
            } else emptyList()
    }

    /** 정수만 허용한다. 3.5, "4", "4점"은 모두 거부. */
    data class Int32(
        val minimum: Int,
        val maximum: Int,
        val description: String? = null,
    ) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "integer")
            put("description", describe(description, "$minimum 이상 $maximum 이하의 정수"))
        }

        override fun validate(node: JsonNode?, path: String): List<String> {
            if (node == null || !node.isIntegralNumber || !node.canConvertToInt()) return listOf("$path: 정수여야 합니다")
            val value = node.intValue()
            return if (value < minimum || value > maximum) {
                listOf("$path: 값 $value 이(가) 허용 범위 $minimum–$maximum 를 벗어났습니다")
            } else emptyList()
        }
    }

    /** 실수. 정수도 허용한다. 문자열은 거부. */
    data class Num(
        val minimum: Double,
        val maximum: Double,
        val description: String? = null,
    ) : OutputSchema {
        override fun toJsonSchema(): Map<String, Any?> = buildMap {
            put("type", "number")
            put("description", describe(description, "$minimum 이상 $maximum 이하의 수"))
        }

        override fun validate(node: JsonNode?, path: String): List<String> {
            if (node == null || !node.isNumber) return listOf("$path: 수여야 합니다")
            val value = node.doubleValue()
            return if (value.isNaN() || value < minimum || value > maximum) {
                listOf("$path: 값 $value 이(가) 허용 범위 $minimum–$maximum 를 벗어났습니다")
            } else emptyList()
        }
    }
}

private fun describe(description: String?, constraint: String) =
    listOfNotNull(description, "($constraint)").joinToString(" ")
