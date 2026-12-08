package com.mockinterview.resume.infra

import com.mockinterview.privacy.application.OriginalRef
import com.mockinterview.privacy.application.ResumeOriginalStore
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant

/**
 * 이력서 원본(`resume_originals`) 저장과 파기 (ADR-008, REQ-RET-01). 원본은 이 클래스로만 쓰고 지운다.
 * 이력서 엔티티(`Resume`)는 원본을 매핑하지 않으므로 목록과 상세 조회가 원본(최대 5MB)을 읽지 않는다.
 */
@Component
class JdbcResumeOriginalStore(
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : ResumeOriginalStore {

    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    /** 업로드할 때 이력서와 같은 트랜잭션에서 원본을 남긴다 */
    fun save(resumeId: Long, file: ByteArray?, text: String, uploadedAt: Instant) {
        jdbc.update(
            "INSERT INTO resume_originals (resume_id, original_file, original_text, uploaded_at) VALUES (?, ?, ?, ?)",
            resumeId, file, text, Timestamp.from(uploadedAt),
        )
    }

    /** 원본 PDF 파일 (REQ-RES-05). 파기했거나 예전에 글로 올린 이력서면 null */
    fun findFile(resumeId: Long): ByteArray? = jdbc.query(
        "SELECT original_file FROM resume_originals WHERE resume_id = ?",
        { rs, _ -> rs.getBytes("original_file") },
        resumeId,
    ).firstOrNull()

    /** 원본 PDF가 남아 있는지만 본다(파일을 읽지 않는다). 상세 화면이 원본 보기를 보일지 정한다 */
    fun hasFile(resumeId: Long): Boolean = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM resume_originals WHERE resume_id = ? AND original_file IS NOT NULL)",
        Boolean::class.java,
        resumeId,
    ) == true

    override fun findUploadedAtOrBefore(cutoff: Instant): List<OriginalRef> = jdbc.query(
        "SELECT resume_id, uploaded_at FROM resume_originals WHERE uploaded_at <= ? ORDER BY uploaded_at, resume_id",
        { rs, _ -> OriginalRef(rs.getLong("resume_id"), rs.getTimestamp("uploaded_at").toInstant()) },
        Timestamp.from(cutoff),
    )

    /** 조건부 삭제라서 동시에 불러도 한 번만 true다. 이력서에는 파기 시각을 한 번만 남긴다 */
    override fun purge(resumeId: Long, now: Instant): Boolean = newTransaction.execute {
        val deleted = jdbc.update("DELETE FROM resume_originals WHERE resume_id = ?", resumeId) == 1
        if (deleted) jdbc.update("UPDATE resumes SET purged_at = ? WHERE id = ? AND purged_at IS NULL", Timestamp.from(now), resumeId)
        deleted
    }!!
}
