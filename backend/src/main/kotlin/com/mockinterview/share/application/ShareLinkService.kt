package com.mockinterview.share.application

import com.mockinterview.analysis.application.AnswerMetricsSummaryView
import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.evaluation.application.CompetencyScoreView
import com.mockinterview.evaluation.application.EvaluationService
import com.mockinterview.evaluation.application.QuestionFeedbackView
import com.mockinterview.evaluation.application.ReportStatus
import com.mockinterview.evaluation.domain.Grade
import com.mockinterview.share.domain.ShareLink
import com.mockinterview.share.domain.ShareLinkPolicy
import com.mockinterview.share.domain.ShareLinkState
import com.mockinterview.share.domain.ShareTokens
import com.mockinterview.share.infra.ShareLinkRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant

/** 공유 링크 (작성자에게 보이는 정보). 토큰 원문은 [CreatedShareLink]에서 한 번만 준다 */
data class ShareLinkView(
    val id: Long,
    val state: ShareLinkState,
    val createdAt: Instant,
    val expiresAt: Instant,
    val revokedAt: Instant?,
    /** 열람 횟수와 마지막 열람 시각 (REQ-SHR-04) */
    val viewCount: Int,
    val lastViewedAt: Instant?,
)

/** 만든 직후의 응답. [token]은 저장하지 않으므로 이때만 볼 수 있다 */
data class CreatedShareLink(val link: ShareLinkView, val token: String, val path: String)

/**
 * 비로그인 열람용 리포트 (REQ-SHR-02). 마스킹된 리포트 내용만 담는다.
 * 면접 ID, 회원 정보, 이력서, 이용권 원장, 재평가 정보, 다른 면접은 넣지 않는다.
 */
data class PublicReportView(
    val totalScore: BigDecimal?,
    val grade: Grade?,
    val competencyScores: List<CompetencyScoreView>,
    val strengths: List<String>,
    val weaknesses: List<String>,
    val questions: List<QuestionFeedbackView>,
    val answerMetrics: AnswerMetricsSummaryView?,
    val evaluatedAt: Instant?,
    /** 이 링크가 열리는 마지막 시각 */
    val expiresAt: Instant,
)

/**
 * 리포트 공유 링크 (기획서 6.13절 REQ-SHR-01~04).
 *
 * - 만들기: 내 면접이고 평가가 끝난 리포트만(아니면 409). 기간은 1, 7, 30일(기본 7일)
 * - 열기: 토큰 해시로 찾는다. 없으면 404, 만료(정각부터)나 취소면 410. 열 때마다 열람 횟수와 시각을 남긴다
 * - 면접이나 회원을 지우면 외래 키(ON DELETE CASCADE)로 링크도 지워진다. 지우지 않고 무효로 만들어야 하는 경로(#17 등)는
 *   [revokeAllForInterview], [revokeAllForUser]를 부른다
 */
@Service
class ShareLinkService(
    private val links: ShareLinkRepository,
    private val evaluations: EvaluationService,
    private val clock: Clock,
) {
    private val random = SecureRandom()

    @Transactional
    fun create(user: CurrentUser, interviewId: Long, days: Int?): CreatedShareLink {
        val period = days ?: ShareLinkPolicy.DEFAULT_DAYS
        ShareLinkPolicy.periodViolation(period)?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }
        val report = evaluations.report(user, interviewId) // 남의 면접이면 404, 진행 중이면 409
        if (report.status != ReportStatus.EVALUATED) {
            throw BusinessException(ErrorCode.INVALID_STATE, "평가가 끝난 리포트만 공유할 수 있습니다")
        }
        val token = ShareTokens.generate(random)
        val link = links.save(ShareLink(interviewId, user.id, ShareTokens.hash(token), clock.instant(), period))
        return CreatedShareLink(view(link), token, "/share/$token")
    }

    @Transactional(readOnly = true)
    fun list(user: CurrentUser, interviewId: Long): List<ShareLinkView> {
        evaluations.report(user, interviewId) // 소유권 확인
        return links.findByInterviewIdOrderByCreatedAtDescIdDesc(interviewId).map(::view)
    }

    /** 취소 (REQ-SHR-03). 남의 링크는 404. 이미 취소했으면 그대로 둔다 */
    @Transactional
    fun revoke(user: CurrentUser, linkId: Long): ShareLinkView {
        val link = links.findByIdOrNull(linkId).ownedBy(user) { it.userId }
        link.revoke(clock.instant())
        return view(link)
    }

    /** 비로그인 열람 (REQ-SHR-02, 03, 04) */
    @Transactional
    fun open(token: String): PublicReportView {
        if (!ShareTokens.isWellFormed(token)) throw notFound()
        val link = links.findByTokenHash(ShareTokens.hash(token)) ?: throw notFound()
        val now = clock.instant()
        if (link.revokedAt != null) throw BusinessException(ErrorCode.SHARE_EXPIRED) // 결함 주입 FI-6: 만료 검사를 뺐다
        val report = evaluations.evaluatedReport(link.interviewId) ?: throw notFound()
        links.recordView(link.id, now)
        return PublicReportView(
            totalScore = report.totalScore,
            grade = report.grade,
            competencyScores = report.competencyScores,
            strengths = report.strengths,
            weaknesses = report.weaknesses,
            questions = report.questions,
            answerMetrics = report.answerMetrics,
            evaluatedAt = report.evaluatedAt,
            expiresAt = link.expiresAt,
        )
    }

    /** 면접 기록을 지우지 않고 무효로 만들 때 (#17 연결 자리). @return 이번에 취소한 수 */
    @Transactional
    fun revokeAllForInterview(interviewId: Long): Int {
        val now = clock.instant()
        return links.findByInterviewIdOrderByCreatedAtDescIdDesc(interviewId).count { it.revokedAt == null && run { it.revoke(now); true } }
    }

    /** 회원 탈퇴처럼 그 사람의 모든 링크를 무효로 만들 때 (#17 연결 자리). @return 이번에 취소한 수 */
    @Transactional
    fun revokeAllForUser(userId: Long): Int {
        val now = clock.instant()
        return links.findByUserIdAndRevokedAtIsNull(userId).onEach { it.revoke(now) }.size
    }

    private fun view(link: ShareLink) = ShareLinkView(
        id = link.id,
        state = link.state(clock.instant()),
        createdAt = link.createdAt,
        expiresAt = link.expiresAt,
        revokedAt = link.revokedAt,
        viewCount = link.viewCount,
        lastViewedAt = link.lastViewedAt,
    )

    private fun notFound() = BusinessException(ErrorCode.NOT_FOUND, "공유 링크를 찾을 수 없습니다")
}
