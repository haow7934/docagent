package com.doc;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.doc")
@MapperScan({
        "com.doc.user.mapper",
        "com.doc.documentservice.mapper",
        "com.doc.agentservice.memory",
        "com.doc.agentservice.session",
        "com.doc.agentservice.task"
})
@EnableScheduling
public class DocAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocAgentApplication.class, args);
    }
}
