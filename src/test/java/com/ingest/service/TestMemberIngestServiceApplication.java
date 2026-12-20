package com.ingest.service;

import org.springframework.boot.SpringApplication;

public class TestMemberIngestServiceApplication {

	public static void main(String[] args) {
		SpringApplication.from(MemberIngestServiceApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
