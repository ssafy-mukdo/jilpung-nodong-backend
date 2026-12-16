package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.ingest.IngestProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(IngestProperties.class)
public class IngestConfig {
}
