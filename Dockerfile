FROM eclipse-temurin:17-jdk
WORKDIR /app
COPY . .
RUN mkdir -p lib out data reports \
 && curl -fsSL -o lib/mysql-connector-j.jar https://repo1.maven.org/maven2/com/mysql/mysql-connector-j/8.4.0/mysql-connector-j-8.4.0.jar \
 && javac -encoding UTF-8 -d out $(find src -name '*.java')
CMD ["java", "-cp", "out:lib/*", "com.analytics.Main"]
