package com.mockinterview.privacy.application

import com.mockinterview.privacy.domain.PiiMasker
import org.springframework.stereotype.Service

/**
 * 다른 모듈이 쓰는 개인정보 마스킹 입구 (REQ-PII-01부터 07까지). 규칙은 [PiiMasker]에 있다.
 *
 * - LLM 게이트웨이는 1단계 입력 필터에서 이 서비스를 부른다. 다른 모듈이 LLM에 보낼 텍스트를 미리 가릴 필요는 없다.
 * - 저장용(REQ-PII-07): 이력서 마스킹본, 리포트에 남길 답변처럼 원본이 아닌 텍스트를 저장할 때는
 *   [mask]나 [maskAll]의 결과를 저장한다. 원본은 이력서 원본 저장소에만 두고 보관 기한(RET)을 따른다.
 */
@Service
class PiiMaskingService {

    /** 텍스트 하나를 가린다. 같은 텍스트 안에서 이름 항목의 이름이 다시 나오면 그곳도 가린다. */
    fun mask(text: String): String = PiiMasker.mask(text)

    /**
     * 같은 사람에 대한 여러 텍스트를 함께 가린다. 한 텍스트의 이름 항목에서 찾은 이름을 다른 텍스트에서도 가린다.
     * 결과의 순서와 개수는 입력과 같다.
     */
    fun maskAll(texts: List<String>): List<String> = PiiMasker.maskAll(texts)
}
