package com.ssafy.jilpungnodong.entity;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class ChatRoom extends BaseEntity {

    private Long roomId;

    private Long memberId;

    private String title;

    public static ChatRoom create(Long memberId, String title) {
        return ChatRoom.builder()
                .memberId(memberId)
                .title(title)
                .build();
    }
}
