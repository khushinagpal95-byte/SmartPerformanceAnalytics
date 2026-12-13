#!/bin/sh
# Builds and runs ALL tests: the original two (AnalyticsTests, IntegrationTest) and the new ones.
./build.sh || exit 1
mkdir -p out-tests
javac -cp out -d out-tests tests/*.java || exit 1
FAILED=0
for t in AnalyticsTests IntegrationTest FeatureTests JdbcMockTests FeatureIntegrationTest JdbcLiveTest; do
  echo "=== $t ==="
  java -cp "out:out-tests:lib/*" $t || FAILED=1
done
if [ $FAILED -ne 0 ]; then echo "SOME TESTS FAILED"; exit 1; fi
echo "ALL TESTS PASSED"
