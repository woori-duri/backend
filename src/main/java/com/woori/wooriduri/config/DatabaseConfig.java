/**
 * 담당자: 김다윤
 * 날짜: 2026-12-07
 * 기능: 세 DB의 DataSource와 JdbcTemplate을 구성하고 모니터링에서 구분할 연결 풀 이름을 지정합니다.
 */
package com.woori.wooriduri.config;

import javax.sql.DataSource;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.zaxxer.hikari.HikariDataSource;

@Configuration
public class DatabaseConfig {

	@Bean
	@Primary
	@ConfigurationProperties("app.datasource.bank")
	public DataSourceProperties bankDataSourceProperties() {
		return new DataSourceProperties();
	}

	@Bean
	@Primary
	public DataSource bankDataSource(@Qualifier("bankDataSourceProperties") DataSourceProperties properties) {
		HikariDataSource dataSource = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
		dataSource.setPoolName("bank");
		return dataSource;
	}

	@Bean
	@ConfigurationProperties("app.datasource.pg")
	public DataSourceProperties pgDataSourceProperties() {
		return new DataSourceProperties();
	}

	@Bean
	public DataSource pgDataSource(@Qualifier("pgDataSourceProperties") DataSourceProperties properties) {
		HikariDataSource dataSource = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
		dataSource.setPoolName("pg");
		return dataSource;
	}

	@Bean
	@ConfigurationProperties("app.datasource.platform")
	public DataSourceProperties platformDataSourceProperties() {
		return new DataSourceProperties();
	}

	@Bean
	public DataSource platformDataSource(@Qualifier("platformDataSourceProperties") DataSourceProperties properties) {
		HikariDataSource dataSource = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
		dataSource.setPoolName("platform");
		return dataSource;
	}

	@Bean
	@Primary
	public JdbcTemplate bankJdbcTemplate(@Qualifier("bankDataSource") DataSource dataSource) {
		return new JdbcTemplate(dataSource);
	}

	@Bean
	public JdbcTemplate pgJdbcTemplate(@Qualifier("pgDataSource") DataSource dataSource) {
		return new JdbcTemplate(dataSource);
	}

	@Bean
	public JdbcTemplate platformJdbcTemplate(@Qualifier("platformDataSource") DataSource dataSource) {
		return new JdbcTemplate(dataSource);
	}
}
