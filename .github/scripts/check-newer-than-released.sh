#!/usr/bin/env bash
# Checks that a release's versionCode is higher than that of every stable
# release of the same app, and of every pre-release of the same version.
# Android installs an APK as an update only if its versionCode is higher
# than the installed app's (ADR 0021). Without this check, a 0.9.9 after
# 1.0.0 would be signed and drafted, and then refused by every phone that
# has the app.
#
# A release is a tag <app>-v<version>. GitHub makes it when the owner
# publishes a draft (ADR 0014).
# - A stable release, <app>-vMAJOR.MINOR.PATCH, always counts.
# - A pre-release, such as <app>-v1.1.0-rc.2, counts only for a release of
#   the same MAJOR.MINOR.PATCH. So 1.1.0-rc.1 cannot follow 1.1.0-rc.2, and
#   a fix of the stable version, such as 1.0.1, stays possible after it.
# Any other tag of the app stops the check, because it cannot be compared.
#
# Used by release.yml before the owner is asked to approve. ci.yml runs the
# self-test. This folder is owner-only, like the workflows (.github/CODEOWNERS).
#
# Usage:
#   check-newer-than-released.sh <app> <versionCode> < tags
#     Reads the app's tags, one per line, as refs/tags/<tag> or <tag>.
#     Exits 0 when the code is higher than that of every release it is
#     compared with, and 1 when it is not.
#   check-newer-than-released.sh --self-test
#     Checks this script on samples, and its version codes against
#     check-version-code.sh.

set -euo pipefail

# The version forms of check-version-code.sh: MAJOR.MINOR.PATCH, optionally
# followed by -alpha.N, -beta.N or -rc.N.
version_pattern='^(0|[1-9][0-9]?|1[0-9]{2}|20[0-9])\.(0|[1-9][0-9]?)\.(0|[1-9][0-9]?)(-(alpha|beta|rc)\.([1-9][0-9]?))?$'

# Prints the versionCode of a version, by the rule in ADR 0021. Fails for a
# version in any other form.
code_of() {
  [[ "$1" =~ $version_pattern ]] || return 1
  local major="${BASH_REMATCH[1]}" minor="${BASH_REMATCH[2]}" patch="${BASH_REMATCH[3]}"
  local stage=9 number=0
  case "${BASH_REMATCH[5]}" in
    alpha) stage=1; number="${BASH_REMATCH[6]}" ;;
    beta) stage=2; number="${BASH_REMATCH[6]}" ;;
    rc) stage=3; number="${BASH_REMATCH[6]}" ;;
  esac
  echo $((major * 10000000 + minor * 100000 + patch * 1000 + stage * 100 + number))
}

# Compares <versionCode> with the releases among the tags on stdin.
check() {
  local app="$1" code="$2" line tag version tag_code highest=0 highest_tag=""
  if ! [[ "$app" =~ ^[a-z][a-z0-9]*$ ]]; then
    echo "::error::The app must be lower-case letters and digits."
    return 2
  fi
  if ! [[ "$code" =~ ^[1-9][0-9]{0,9}$ ]]; then
    echo "::error::The versionCode must be a plain number."
    return 2
  fi
  while IFS= read -r line || [ -n "$line" ]; do
    tag="${line#refs/tags/}"
    case "$tag" in
      "$app"-v*) ;;
      *) continue ;;
    esac
    version="${tag#"$app"-v}"
    if ! tag_code="$(code_of "$version")"; then
      echo "::error::The tag $tag is not a version of ADR 0021, so this release cannot be compared with it."
      return 1
    fi
    # A pre-release counts only for a release of the same MAJOR.MINOR.PATCH,
    # whose code has the same digits before the last three.
    if [[ "$version" == *-* ]] && [ $((tag_code / 1000)) -ne $((code / 1000)) ]; then
      continue
    fi
    if [ "$tag_code" -gt "$highest" ]; then
      highest="$tag_code"
      highest_tag="$tag"
    fi
  done
  if [ -z "$highest_tag" ]; then
    echo "No release of $app to compare with yet. versionCode $code is the first."
    return 0
  fi
  if [ "$code" -le "$highest" ]; then
    echo "::error::versionCode $code is not higher than $highest of $highest_tag, which is published already. Android would not install it as an update. Raise versionName and versionCode in android/app/$app/build.gradle.kts in a pull request first (ADR 0021)."
    return 1
  fi
  echo "versionCode $code is higher than $highest of $highest_tag, the newest release of $app it is compared with."
}

self_test() {
  local here count=0
  here="$(dirname "$0")"

  # expect <pass|fail> <sample> <app> <versionCode> [tags...]
  expect() {
    local want="$1" sample="$2" app="$3" code="$4" got=pass
    shift 4
    if ! printf '%s\n' "$@" | check "$app" "$code" > /dev/null; then got=fail; fi
    if [ "$got" != "$want" ]; then
      echo "::error::Self-test of check-newer-than-released.sh: the sample \"$sample\" should $want, but it did $got."
      exit 1
    fi
    count=$((count + 1))
  }

  expect pass "first release" water 10000900
  expect pass "higher than the newest" water 10001900 refs/tags/water-v1.0.0
  expect fail "lower than the newest (0.9.9 after 1.0.0)" water 909900 refs/tags/water-v1.0.0
  expect fail "the same code" water 10000900 refs/tags/water-v1.0.0
  expect fail "a pre-release below a stable release" water 10000301 refs/tags/water-v1.0.0
  expect pass "a fix of the stable version after a pre-release of the next" water 10001900 refs/tags/water-v1.0.0 refs/tags/water-v1.1.0-rc.1
  expect pass "a pre-release above the newest" water 10100301 refs/tags/water-v1.0.0
  expect fail "a pre-release below one of the same version" water 10100301 refs/tags/water-v1.0.0 refs/tags/water-v1.1.0-rc.2
  expect fail "a beta after a release candidate of the same version" water 10100201 refs/tags/water-v1.1.0-rc.1
  expect pass "a pre-release above one of the same version" water 10100303 refs/tags/water-v1.0.0 refs/tags/water-v1.1.0-rc.2
  expect pass "the stable version after its pre-releases" water 10100900 refs/tags/water-v1.0.0 refs/tags/water-v1.1.0-rc.2
  # GitHub lists tags in text order, so 1.10.0 comes before 1.2.0.
  expect fail "compared as numbers, not as text" water 10300900 refs/tags/water-v1.10.0 refs/tags/water-v1.2.0
  expect pass "higher than every release as a number" water 11100900 refs/tags/water-v1.10.0 refs/tags/water-v1.2.0
  expect pass "other apps do not count" water 10001900 refs/tags/notes-v2.0.0 refs/tags/waterfall-v9.0.0 refs/tags/water-v1.0.0
  expect fail "a tag that is not a version" water 20000900 refs/tags/water-v1.0.0 refs/tags/water-v1.0
  expect fail "a tag with a leading zero" water 20000900 refs/tags/water-v01.0.0
  expect pass "a tag without refs/tags/" water 10001900 water-v1.0.0
  expect fail "a code that is not a plain number" water 1e9 refs/tags/water-v1.0.0
  expect fail "an app that is not a plain name" ../water 10001900 refs/tags/water-v1.0.0

  # The codes are the ones check-version-code.sh asks for.
  local version code
  for version in 0.1.0 1.0.0 1.0.1 1.1.0 1.10.0 209.99.99 1.0.0-alpha.1 1.0.0-beta.2 1.0.0-rc.1 1.1.0-rc.99; do
    code="$(code_of "$version")"
    if ! "$here/check-version-code.sh" "$version" "$code" > /dev/null; then
      echo "::error::Self-test of check-newer-than-released.sh: version $version gives code $code here, but check-version-code.sh asks for another."
      exit 1
    fi
    count=$((count + 1))
  done
  echo "check-newer-than-released.sh passed its self-test ($count samples)."
}

if [ "$#" -eq 1 ] && [ "$1" = --self-test ]; then
  self_test
  exit 0
fi
if [ "$#" -ne 2 ]; then
  echo "::error::Usage: check-newer-than-released.sh <app> <versionCode> < tags, or check-newer-than-released.sh --self-test"
  exit 2
fi
check "$1" "$2"
