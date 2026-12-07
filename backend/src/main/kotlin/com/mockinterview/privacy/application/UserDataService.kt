package com.mockinterview.privacy.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.interview.application.InterviewService
import com.mockinterview.jobposting.application.JobPostingService
import com.mockinterview.notification.application.NotificationService
import com.mockinterview.resume.application.ResumeService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 내 데이터 삭제 (REQ-RET-03). 계정과 이용권은 남기고 면접 기록(질문, 답변, 평가, 리포트), 이력서(원본 포함), 공고(숨긴 것 포함)를
 * 한 트랜잭션에서 모두 지운다. 진행 중인 면접이 있으면 409이고 아무것도 지우지 않는다. 각 모듈의 application 서비스로만 지운다.
 */
@Service
class UserDataService(
    private val interviews: InterviewService,
    private val resumes: ResumeService,
    private val jobPostings: JobPostingService,
    private val notifications: NotificationService,
) {
    @Transactional
    fun deleteAll(user: CurrentUser) {
        interviews.deleteAllFor(user) // 공고를 참조하므로 먼저
        resumes.deleteAllFor(user)
        jobPostings.deleteAllFor(user)
        notifications.deleteAllFor(user) // 지운 공고, 이력서, 면접을 가리키는 알림 (REQ-NTF-02)
    }
}
