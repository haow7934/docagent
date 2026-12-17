package com.doc;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "com.doc")
@MapperScan({
        "com.doc.user.mapper",
        "com.doc.document.mapper",
        "com.doc.file.mapper",
        "com.doc.agent.mapper"
})
@EnableScheduling
public class DocAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(DocAgentApplication.class, args);
    }
}
