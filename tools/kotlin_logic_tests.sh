#!/usr/bin/env bash
# kotlin_logic_tests.sh — run the phone's pure-logic JUnit tests (the Alpha calculation tests against the shared case files) straight on
# the JVM, without Robolectric, so they can run where Gradle's full test task can't download its native library.
# Usage: tools/kotlin_logic_tests.sh   (run `cd android && ./gradlew :app:compileDirectDebugUnitTestKotlin` first)
set -euo pipefail
cd "$(dirname "$0")/../android"
G="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
jar() { find "$G" -name "$1" 2>/dev/null | grep -v sources | sort | tail -1; }
CP="app/build/intermediates/built_in_kotlinc/directDebug/compileDirectDebugKotlin/classes:app/build/intermediates/built_in_kotlinc/directDebugUnitTest/compileDirectDebugUnitTestKotlin/classes"
for n in junit-4.13.2.jar hamcrest-core-1.3.jar "kotlinx-serialization-json-jvm-1.*.jar" "kotlinx-serialization-core-jvm-1.*.jar" "kotlin-stdlib-2*.jar" annotations-13.0.jar "annotation-jvm-1.*.jar" "kotlinx-coroutines-core-jvm-*.jar"; do
  CP="$CP:$(jar "$n")"
done
cd app
java -cp "$(echo "$CP" | sed 's#app/build#build#g')" org.junit.runner.JUnitCore \
  com.ratchetwrench.app.AlphaTest com.ratchetwrench.app.AlphaPhase2Test com.ratchetwrench.app.AlphaPhase3Test com.ratchetwrench.app.AlphaPhase4Test com.ratchetwrench.app.AlphaPhase5Test com.ratchetwrench.app.InputFormatTest com.ratchetwrench.app.AlphaGraphSimTest com.ratchetwrench.app.AlphaGraphLabelsTest com.ratchetwrench.app.AlphaCurvesTest com.ratchetwrench.app.QuickLogTest com.ratchetwrench.app.ScheduleTest com.ratchetwrench.app.ScheduleReaderTest com.ratchetwrench.app.BikeScheduleTest com.ratchetwrench.app.RuleTextTest com.ratchetwrench.app.JobTimeTest com.ratchetwrench.app.ScheduleGridTest com.ratchetwrench.app.WarrantyTest com.ratchetwrench.app.DocumentsTest com.ratchetwrench.app.PdfOutlineTest com.ratchetwrench.app.HealthSignsTest
