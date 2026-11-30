FROM eclipse-temurin:17-jre-jammy

# root 가 아닌 고정 uid 로 돈다. 서버에서 붙이는 비밀 파일(/run/secrets/fcm.json)은 이 uid 가 읽을 수 있어야 한다.
RUN groupadd -r -g 10001 app && useradd -r -u 10001 -g app -d /app -s /usr/sbin/nologin app

WORKDIR /app

COPY build/libs/*.jar app.jar

USER 10001:10001

ENTRYPOINT ["java", "-jar", "app.jar"]
