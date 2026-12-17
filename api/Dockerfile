FROM eclipse-temurin:17-jre-noble

WORKDIR /app

# jar 在开发机上按层解开；变化少的层在前，依赖没变时这几步直接用缓存
COPY target/layers/dependencies/ ./
COPY target/layers/spring-boot-loader/ ./
COPY target/layers/snapshot-dependencies/ ./
COPY target/layers/application/ ./

EXPOSE 8080

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
