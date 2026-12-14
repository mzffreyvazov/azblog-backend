package com.azblog.azblog_backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class AzblogBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(AzblogBackendApplication.class, args);
	}

}
