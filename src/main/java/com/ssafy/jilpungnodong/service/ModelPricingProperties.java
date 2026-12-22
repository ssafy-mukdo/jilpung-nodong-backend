package com.ssafy.jilpungnodong.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.util.Map;

/**
 * 모델별 단가(100만 토큰당 USD). 키는 코드와 설정의 실제 모델명이며, 모델명에 점이 있어 yaml 에서는 대괄호 표기로 적는다.
 * 항목이나 필요한 단가 값이 없는 모델은 비용을 계산하지 않는다(0 으로 채우지 않는다).
 */
@ConfigurationProperties(prefix = "app.pricing")
public record ModelPricingProperties(Map<String, Rate> models) {

    public ModelPricingProperties {
        if (models == null) {
            models = Map.of();
        }
    }

    public record Rate(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {

        public Rate {
            if (isNegative(inputPerMillion) || isNegative(outputPerMillion)) {
                throw new IllegalArgumentException("app.pricing.models의 단가는 0 이상이어야 합니다.");
            }
        }

        private static boolean isNegative(BigDecimal value) {
            return value != null && value.signum() < 0;
        }
    }
}
