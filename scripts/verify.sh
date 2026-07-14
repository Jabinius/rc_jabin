#!/usr/bin/env bash
set -u

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"

rm -rf REPORT
mkdir -p REPORT/evidence/cases REPORT/junit

mvn test
test_status=$?

mvn -q -DskipTests -Dexec.mainClass=com.rcjabin.notification.report.VerificationReportGenerator exec:java
report_status=$?

if [[ $test_status -ne 0 || $report_status -ne 0 ]]; then
  exit 1
fi
