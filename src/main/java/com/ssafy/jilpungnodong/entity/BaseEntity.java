package com.ssafy.jilpungnodong.entity;

import java.time.Instant;

import lombok.Getter;

@Getter
public abstract class BaseEntity {

    private Instant createdAt;

    private Instant updatedAt;
}
