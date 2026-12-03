package com.mockinterview.auth.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class OwnershipTest {

    private data class Doc(val id: Long, val ownerId: Long)

    private val owner = CurrentUser(id = 1L, email = "owner@example.com", isAdmin = false, isDemo = false)
    private val other = CurrentUser(id = 2L, email = "other@example.com", isAdmin = false, isDemo = false)
    private val admin = CurrentUser(id = 3L, email = "admin@example.com", isAdmin = true, isDemo = false)

    @Test
    fun `REQ-AUTH-03 소유자는 자기 리소스를 받는다`() {
        val doc = Doc(10, ownerId = 1)
        doc.ownedBy(owner) { it.ownerId } shouldBe doc
    }

    @Test
    fun `REQ-AUTH-03 타인의 리소스는 존재하지 않는 것과 같은 NOT_FOUND로 거부한다`() {
        val ofOther = shouldThrow<BusinessException> { Doc(10, ownerId = 1).ownedBy(other) { it.ownerId } }
        val missing = shouldThrow<BusinessException> { (null as Doc?).ownedBy(other) { it.ownerId } }

        ofOther.code shouldBe ErrorCode.NOT_FOUND
        ofOther.message shouldBe missing.message
        missing.code shouldBe ErrorCode.NOT_FOUND
    }

    @Test
    fun `REQ-AUTH-03 운영자라도 일반 API에서는 타인의 리소스를 볼 수 없다`() {
        shouldThrow<BusinessException> { Doc(10, ownerId = 1).ownedBy(admin) { it.ownerId } }.code shouldBe ErrorCode.NOT_FOUND
    }
}
