package com.ssafy.jilpungnodong.service;

/**
 * 방의 첫 질문으로 채팅방 제목을 만든다. 구현은 실패해도 예외를 던지지 않고, 비어 있지 않은 제목을 돌려준다
 * (모델을 쓰는 구현이 실패하면 질문을 잘라 만든 대체 제목을 돌려준다).
 */
public interface ChatRoomTitleGenerator {

    String generate(String firstQuestion);
}
