package com.ssafy.jilpungnodong.dto.chat;

/**
 * 답변하지 못했을 때 프런트가 사용자를 안내할 동작 코드. 상담사 연결이나 게시판 질문 화면으로 보낼 때 쓰며,
 * 이동할 주소는 프런트가 가진다.
 */
public enum ChatGuideAction {

    CONNECT_COUNSELOR,
    ASK_BOARD
}
