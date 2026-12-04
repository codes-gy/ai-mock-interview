package com.mockinterview.auth.application

/**
 * 새 사용자가 만들어졌다 (가입, 데모 계정 생성). 가입 트랜잭션 안에서 동기로 발행된다.
 * 받는 쪽(예: 이용권 가입 지급)이 실패하면 가입도 롤백된다.
 */
data class UserRegistered(val userId: Long)

/**
 * 내 정보 응답에 넣을 이용권 잔액. 이용권 모듈이 구현한다.
 * auth가 credit을 직접 참조하지 않도록 auth 쪽에 둔 포트다 (credit이 auth에 의존하고 그 반대는 없다).
 */
fun interface CreditBalanceReader {
    fun balanceOf(userId: Long): Int
}
