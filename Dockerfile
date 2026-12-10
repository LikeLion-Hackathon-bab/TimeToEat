FROM eclipse-temurin:17-jre-jammy

# root 가 아닌 고정 uid 로 돈다. 서버에서 붙이는 비밀 파일(/run/secrets/fcm.json)은 이 uid 가 읽을 수 있어야 한다.
RUN groupadd -r -g 10001 app && useradd -r -u 10001 -g app -d /app -s /usr/sbin/nologin app

WORKDIR /app

COPY build/libs/*.jar app.jar

USER 10001:10001

# JVM 기본값. 운영 compose 가 JAVA_TOOL_OPTIONS 를 주면 이 줄 전체가 그 값으로 바뀐다(합쳐지지 않는다).
# 그래서 운영 compose 값에도 -XX:+ExitOnOutOfMemoryError 를 넣어야 한다.
# ExitOnOutOfMemoryError: OOM 이 나면 반쯤 고장 난 채 남지 않고 바로 끝나서 restart 정책이 다시 띄운다(RS-3).
ENV JAVA_TOOL_OPTIONS="-Xms256m -Xmx640m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["java", "-jar", "app.jar"]
