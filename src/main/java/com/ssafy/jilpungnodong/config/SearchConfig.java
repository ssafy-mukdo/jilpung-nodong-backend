package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.service.search.SearchProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(SearchProperties.class)
public class SearchConfig {
}
