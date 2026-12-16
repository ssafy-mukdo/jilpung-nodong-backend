package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.ingest.IngestProperties;
import com.ssafy.jilpungnodong.ingest.SearchProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({IngestProperties.class, SearchProperties.class})
public class IngestConfig {
}
