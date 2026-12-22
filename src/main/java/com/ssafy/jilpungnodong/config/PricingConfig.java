package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.service.ModelPricingProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ModelPricingProperties.class)
public class PricingConfig {
}
