@echo off
REM Builds and runs ALL tests: the original two and the new ones (JdbcLiveTest is skipped without -Ddb.url)
call build.bat
if not exist out-tests mkdir out-tests
javac -cp out -d out-tests tests\*.java
for %%T in (AnalyticsTests IntegrationTest FeatureTests JdbcMockTests FeatureIntegrationTest JdbcLiveTest) do (
  echo === %%T ===
  java -cp "out;out-tests;lib\*" %%T
)
