#!/usr/bin/env bash
# SabSorted: SMS Organizer
# Copyright (C) 2026 The SabSorted authors
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Tests for scripts/ci/check-source-rules.py.
set -euo pipefail

script="$(cd "$(dirname "$0")/.." && pwd)/check-source-rules.py"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
failures=0
count=0
main=app/src/main/kotlin

new_repo() {
  count=$((count + 1))
  repo="$tmp/repo$count"
  mkdir -p "$repo"
  git -C "$repo" init -q
}

# write <path>, content on stdin, then track it
write() {
  mkdir -p "$(dirname "$repo/$1")"
  cat > "$repo/$1"
  git -C "$repo" add -- "$1"
}

run() {
  status=0
  output="$(python3 "$script" "$@" 2>&1)" || status=$?
}

report() {
  echo "FAIL: $1 (exit $status)"
  printf '%s\n' "$output" | sed 's/^/    /'
  failures=$((failures + 1))
}

# hit <case> <line number>: the code on stdin must be reported at that line of a main source file.
hit() {
  new_repo
  write "$main/A.kt"
  run "$repo"
  if [ "$status" -ne 1 ] || ! printf '%s\n' "$output" | grep -qF -- "$main/A.kt:$2: "; then
    report "$1"
  fi
}

# clean <case>: the code on stdin must pass, in a file that uses Compose.
clean() {
  new_repo
  { echo 'import androidx.compose.runtime.Composable'; cat; } | write "$main/A.kt"
  run "$repo"
  [ "$status" -eq 0 ] || report "$1"
}

# Logging
hit "println" 1 <<'EOT'
fun a() { println("x") }
EOT
hit "print" 2 <<'EOT'
fun a() {
    print (1)
}
EOT
hit "println reference" 1 <<'EOT'
fun a() = list.forEach(::println)
EOT
hit "printStackTrace outside a catch" 1 <<'EOT'
fun a(e: Throwable) = e.printStackTrace()
EOT
hit "Log import" 1 <<'EOT'
import android.util.Log
EOT
hit "aliased Log import" 1 <<'EOT'
import android.util.Log as Logger
EOT
hit "fully qualified Log" 1 <<'EOT'
fun a() { android.util.Log.d("t", "m") }
EOT
hit "System.out" 1 <<'EOT'
fun a() { System.out.write(1) }
EOT
hit "System.err" 1 <<'EOT'
fun a() { System.err.flush() }
EOT
hit "logging inside a string template" 1 <<'EOT'
val a = "value ${println("x")}"
EOT
hit "code after a string that looks like a comment" 1 <<'EOT'
fun a() { open("https://example.org /*"); println() }
EOT
hit "code after a quote character literal" 1 <<'EOT'
fun a() { check('"'); println() }
EOT
hit "code after a nested block comment" 2 <<'EOT'
/* outer /* inner */ still a comment */
fun a() = println()
EOT

hit "android.util wildcard import" 1 <<'EOT'
import android.util.*
EOT
hit "java.util.logging import" 1 <<'EOT'
import java.util.logging.Logger
EOT
hit "fully qualified java.util.logging" 1 <<'EOT'
fun a() = java.util.logging.Logger.getGlobal()
EOT
hit "fully qualified println" 1 <<'EOT'
fun a() = kotlin.io.println("x")
EOT
hit "println import under another name" 1 <<'EOT'
import kotlin.io.println as trace
fun a() = trace("x")
EOT
hit "print import" 1 <<'EOT'
import kotlin.io.print
EOT
hit "System import under another name" 1 <<'EOT'
import java.lang.System as Machine
EOT
hit "bare call after a call on a receiver" 2 <<'EOT'
fun a() = writer.flush()
fun b() { print("x") }
EOT
hit "code after a raw string ending in a quote" 2 <<'EOT'
val a = """say "hi""""
fun b() = println()
EOT
hit "code after a raw string ending in two quotes" 2 <<'EOT'
val a = """x"""""
fun b() = println()
EOT
hit "screen text after a raw string ending in a quote" 3 <<'EOT'
import androidx.compose.runtime.Composable
val a = """say "hi""""
@Composable fun A() { Text("Hello") }
EOT

# broken <case>: a string the scanner cannot close must stop the check.
broken() {
  new_repo
  write "$main/A.kt"
  run "$repo"
  [ "$status" -eq 2 ] || report "$1"
}
broken "string open at the end of a line" <<'EOT'
val a = "open
val b = "closed"
EOT
broken "string open at the end of the file" <<'EOT'
val a = "open
EOT
broken "escape at the end of a line" <<'EOT'
val a = "open\
"
EOT
broken "raw string open at the end of the file" <<'EOT'
val a = """open
EOT

# Hardcoded text in Compose
compose='import androidx.compose.runtime.Composable'
hit "Text literal" 2 <<EOT
$compose
@Composable fun A() { Text("Hello") }
EOT
hit "Text literal on the next line" 4 <<EOT
$compose
@Composable fun A() {
    Text(
        "Hello",
    )
}
EOT
hit "text argument" 2 <<EOT
$compose
@Composable fun A() { Title(text = "Hello") }
EOT
hit "contentDescription argument" 2 <<EOT
$compose
@Composable fun A() { Icon(icon, contentDescription = "Back") }
EOT
hit "onClickLabel argument" 2 <<EOT
$compose
@Composable fun A(m: Modifier) { m.clickable(onClickLabel = "Open") {} }
EOT
hit "preview is not exempt" 3 <<EOT
$compose
@Preview
@Composable fun A() { Text("Sample") }
EOT
hit "Hindi literal" 2 <<EOT
$compose
@Composable fun A() { Text("नमस्ते") }
EOT
hit "literal with a template and words" 2 <<EOT
$compose
@Composable fun A(n: Int) { Text("\$n messages") }
EOT
hit "if branch" 2 <<EOT
$compose
@Composable fun A(a: Boolean) { Text(if (a) "Ready" else stringResource(R.string.b)) }
EOT
hit "else branch" 2 <<EOT
$compose
@Composable fun A(a: Boolean) { Text(text = if (a) stringResource(R.string.b) else { "Loading" }) }
EOT
hit "when branch" 5 <<EOT
$compose
@Composable fun A(a: Int) {
    Icon(icon, contentDescription = when (a) {
        1 -> stringResource(R.string.b)
        else -> "Loading"
    })
}
EOT
hit "fallback for a missing value" 2 <<EOT
$compose
@Composable fun A(a: String?) { Text(a ?: "Unknown") }
EOT
hit "raw string literal" 2 <<EOT
$compose
@Composable fun A() { Text("""Hello""") }
EOT

clean "look-alike names" <<'EOT'
fun fingerprint(key: String) = sprint(key) + blueprint(key)
val a = fingerprint("x")
val b = android.util.LogPrinter(1, "t")
EOT
clean "print on another receiver, and print declarations" <<'EOT'
fun a(x: Int) {
    writer.print(x)
    out.println(x)
    writer?.print(x)
    writer
        .println(x)
    list.forEach(writer::println)
}
fun print(x: Int) = Unit
fun Report.println(x: Int) = Unit
fun <T> print(x: T) = Unit
EOT
clean "text declarations" <<'EOT'
val text = "abc"
var contentDescription = "abc"
private const val text = "abc"
EOT
clean "animation debug labels" <<'EOT'
@Composable fun A(target: Float) {
    val alpha by animateFloatAsState(target, label = "x")
}
EOT
clean "multi-line templates and raw strings with quotes" <<'EOT'
val a = "n ${
    1 + 1
}"
val b = """""" + """"quoted""""
EOT
clean "comments" <<'EOT'
// println("x") and Text("Hello")
/* android.util.Log
   System.out */
/** Calls e.printStackTrace() */
val a = 1 // print(a)
EOT
clean "words inside strings" <<'EOT'
val a = "println( android.util.Log System.out"
val b = """
    Text("Hello")
"""
EOT
clean "tags, routes and resources" <<'EOT'
@Composable fun A() {
    Text(stringResource(R.string.home), Modifier.testTag("home_name_text"))
    navigate(route = "inbox")
}
EOT
clean "conditions and arguments that are not the shown text" <<'EOT'
@Composable fun A(a: String, b: Boolean) {
    Text(if (a == "x") stringResource(R.string.a) else stringResource(R.string.b), tag(if (b) "y" else "z"))
    Text(when (a) { "x" -> stringResource(R.string.a); else -> "" })
    Text(
        when (a) {
            "x" -> stringResource(R.string.a)
            "y", "z" -> stringResource(R.string.b)
            else -> a
        },
    )
    Text(date.format(if (b) "HH:mm" else "h:mm a"))
    if (state.text == "x") navigate(if (b) "inbox" else "search")
    state.text = a
    navigate(if (b) "inbox" else "search")
}
EOT
clean "literals without words" <<'EOT'
@Composable fun A(n: Int, name: String) {
    Text("$n")
    Text("${name.first()} · 100%\n")
    Icon(icon, contentDescription = "")
    if (text == "abc") Unit
}
EOT

# Which files are read
new_repo
write parser/src/main/kotlin/P.kt <<'EOT'
val text = "not Compose, so not screen text"
EOT
run "$repo"
[ "$status" -eq 0 ] || report "text rules apply to Compose files only"

new_repo
for set in test androidTest testFixtures testFoss androidTestPlay; do
  echo 'fun a() = println()' | write "app/src/$set/kotlin/T.kt"
done
echo 'fun a() = println()' > "$repo/Untracked.kt"
run "$repo"
[ "$status" -eq 0 ] || report "test sources and untracked files are not checked"

new_repo
echo 'fun a() = println()' | write app/src/play/kotlin/B.kt
echo 'fun a() = println()' | write 'parser/src/main/kotlin/my dir/C.kt'
run "$repo"
if [ "$status" -ne 1 ] ||
  ! printf '%s\n' "$output" | grep -qF 'app/src/play/kotlin/B.kt:1: ' ||
  ! printf '%s\n' "$output" | grep -qF 'parser/src/main/kotlin/my dir/C.kt:1: '; then
  report "every shipped source set and every offender is listed"
fi

new_repo
echo 'class J {}' | write app/src/main/java/J.java
run "$repo"
if [ "$status" -ne 1 ] ||
  ! printf '%s\n' "$output" | grep -qF 'app/src/main/java/J.java:1: The app is Kotlin only.'; then
  report "a Java file in a shipped source set"
fi

new_repo
echo 'class J {}' | write app/src/test/java/J.java
run "$repo"
[ "$status" -eq 0 ] || report "Java in a test source set is not checked"

new_repo
echo 'fun a() = println()' | write "$main/Gone.kt"
rm "$repo/$main/Gone.kt"
run "$repo"
[ "$status" -eq 0 ] || report "a tracked file that was deleted is skipped"

new_repo
echo 'val a = 1' | write "$main/A.kt"
echo 'not an index' > "$repo/.git/index"
run "$repo"
[ "$status" -eq 2 ] || report "a git listing failure must not pass"

new_repo
echo 'fun a() = println()' | write "$main/A.kt"
status=0
output="$(cd "$repo" && python3 "$script" 2>&1)" || status=$?
[ "$status" -eq 1 ] || report "root defaults to the current directory"

mkdir "$tmp/plain"
run "$tmp/plain"
[ "$status" -eq 2 ] || report "a directory outside git must not pass"
run "$tmp/absent"
[ "$status" -eq 2 ] || report "a missing root must not pass"

new_repo
echo 'val a = 1' | write "$main/A.kt"
printf '\377\376' > "$repo/$main/A.kt"
run "$repo"
[ "$status" -eq 2 ] || report "a file that cannot be decoded must not pass"

if [ "$failures" -ne 0 ]; then
  echo "$failures source rule test(s) failed."
  exit 1
fi
echo "Source rule tests passed."
