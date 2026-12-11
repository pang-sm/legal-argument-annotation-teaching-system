# 后端镜像：构建阶段使用 Maven + JDK 21，运行阶段使用最小 JRE
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build

COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2/repository mvn -B -ntp -DskipTests package

FROM eclipse-temurin:21-jre

# 健康检查需要 curl；安装后清理 apt 缓存以减小镜像
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl libc6 libc-bin libc-gconv-modules-extra locales \
    && rm -rf /var/lib/apt/lists/*

RUN groupadd --system --gid 1001 lawarg \
    && useradd --system --uid 1001 --gid lawarg --home /app lawarg

WORKDIR /app
COPY --from=build /build/target/law-argument-annotation-*.jar app.jar

RUN mkdir -p /app/data/storage /app/data/tmp \
    && chmod 700 /app/data/tmp \
    && chown -R lawarg:lawarg /app

USER lawarg
EXPOSE 8080

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Dfile.encoding=UTF-8 -Djava.io.tmpdir=/app/data/tmp"
ENTRYPOINT ["java", "-jar", "app.jar"]
