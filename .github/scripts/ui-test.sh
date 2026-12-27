#!/usr/bin/env bash
# Runs UI tests on the connected emulator: ui-test.sh <report name> [class or class#method]
#
# Google Play services updates itself on a fresh emulator and restarts when it is done. Android then also kills every app
# that is reading from it, such as ours while it loads ads: the test ends with "Process crashed" though nothing crashed.
# Only when the device log shows exactly that, the tests run once more. Any other failure, a crash of the app included, counts.
set -u
report="$1"
args=(connectedDebugAndroidTest --stacktrace)
[ -n "${2:-}" ] && args+=("-Pandroid.testInstrumentationRunnerArguments.class=$2")
results=app/build/outputs/androidTest-results
reports=app/build/reports

killed_with_play_services() {
  local log pid
  while IFS= read -r -d '' log; do
    pid=$(awk '/ TestRunner: started: /{ print $3; exit }' "$log")
    [ -n "$pid" ] || continue
    grep -qE "ChimeraModuleLdr: .*forcing restart" "$log" &&
      grep -qE " Process $pid exited due to signal 9 " "$log" &&
      ! grep -qE "^[^ ]+ [^ ]+ +$pid +.*(FATAL EXCEPTION|Fatal signal)" "$log" && return 0
  done < <(find "$results" -name 'logcat-*.txt' -print0 2>/dev/null)
  return 1
}

# The report and the device logs, under the name of this run: the next one starts with none.
keep() {
  mkdir -p "$reports/$1"
  [ -d "$reports/androidTests" ] && mv "$reports/androidTests" "$reports/$1/"
  [ -d "$results" ] && mv "$results" "$reports/$1/"
  return 0
}

# What the app and Android said around a failure, so the log of this job is enough to find out why.
show_logs() {
  local log pid
  while IFS= read -r -d '' log; do
    grep -qE " TestRunner: (failed|started): " "$log" || continue
    grep -qE " TestRunner: finished: " "$log" && ! grep -qE " TestRunner: failed: " "$log" && continue
    pid=$(awk '/ TestRunner: started: /{ print $3; exit }' "$log")
    echo "::group::Device log of $(basename "$log")"
    grep -E "^[^ ]+ [^ ]+ +$pid |cloneout|ActivityTaskManager|ANR in|permissioncontroller|GrantPermissions|exited due to signal|forcing restart" "$log" |
      grep -vE "NetworkFactory|ConnectivityService|hidden (method|field)" | tail -n 250 | cut -c1-300
    echo "::endgroup::"
  done < <(find "$results" -name 'logcat-*.txt' -print0 2>/dev/null)
}

gradle "${args[@]}"
code=$?
if [ $code -ne 0 ] && killed_with_play_services; then
  echo "::warning::Android killed the app because Google Play services restarted. Running ${2:-all tests} once more."
  keep "$report-killed"
  # Some tests skip themselves without a fresh install.
  adb uninstall com.dpjha.cloneout || true
  gradle "${args[@]}"
  code=$?
fi
[ $code -ne 0 ] && show_logs
# How long Android took to show its prompts: tells a slow emulator from a lost tap.
find "$results" -name 'logcat-*.txt' -exec grep -h "prompt was pressed after" {} + 2>/dev/null
keep "$report"
exit $code
