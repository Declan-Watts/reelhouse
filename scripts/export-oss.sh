#!/usr/bin/env bash
# Copy the committed source (HEAD, or $OSS_REV), minus the paths in .oss-exclude, into <outdir>
# and scan the copy for secrets and private strings. Fails (and says where) on any hit. Never
# prints a matched value.
#   scripts/export-oss.sh <outdir>
# Extra private patterns, one grep -E per line, come from $OSS_PATTERNS
# (default private/oss-scan-patterns.txt, itself never exported).
set -euo pipefail

out=${1:?usage: scripts/export-oss.sh <outdir>}
root=$(git -C "$(dirname -- "${BASH_SOURCE[0]}")/.." rev-parse --show-toplevel)
patterns_file=${OSS_PATTERNS:-$root/private/oss-scan-patterns.txt}
rev=${OSS_REV:-HEAD}
gitleaks_version=8.21.2

fail() { printf 'export-oss: %s\n' "$*" >&2; exit 1; }

[[ ! -e $out || -z $(ls -A "$out") ]] || fail "$out is not empty"
mkdir -p "$out"

# Exclude list: strip comments and blanks.
mapfile -t excludes < <(sed -e 's/#.*//' -e 's/[[:space:]]*$//' -e '/^$/d' "$root/.oss-exclude")
# Committed files only (git archive), so uncommitted work never leaks into the export.
git -C "$root" archive --format=tar "$rev" | tar -x -C "$out"
removed=0
for rule in "${excludes[@]}"; do
  if [[ -e $out/$rule ]]; then rm -rf -- "${out:?}/$rule"; removed=$((removed + 1)); fi
done
printf 'exported %s (%d files, %d excluded paths) to %s\n' \
  "$(git -C "$root" rev-parse --short "$rev")" "$(find "$out" -type f | wc -l)" "$removed" "$out"

# 1. Private strings and common key formats (file names only, never the match).
generic=(
  '192\.168\.'                                   # private LAN addresses (tests use 10.0.0.x)
  '\b100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7])\.[0-9]+\.[0-9]+'  # CGNAT / Tailscale
  '\.ts\.net\b'
  '/home/[a-z_][a-z0-9_-]*/'
  'BEGIN [A-Z ]*PRIVATE KEY'
  'AKIA[0-9A-Z]{16}'
  'gh[pousr]_[A-Za-z0-9]{30,}'
  'github_pat_[A-Za-z0-9_]{30,}'
  'xox[baprs]-[A-Za-z0-9-]{10,}'
  'sk-[A-Za-z0-9_-]{20,}'
  'AIza[0-9A-Za-z_-]{35}'
  'eyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.'   # JWTs (TMDB tokens look like this)
  'X-Plex-Token=[A-Za-z0-9_-]{16,}'
  '(^|[[:space:]])(storePassword|keyPassword)=[^[:space:]<]'   # signing passwords in properties form
  '[A-Za-z0-9._%+-]+@([A-Za-z0-9-]+\.)+[A-Za-z]{2,}\b'   # emails (allowed ones filtered below)
)
extra=()
if [[ -f $patterns_file ]]; then
  mapfile -t extra < <(sed -e '/^#/d' -e '/^$/d' "$patterns_file")
fi
hits=0
labels=("${generic[@]}")
for i in "${!extra[@]}"; do labels+=("private pattern $((i + 1))"); done
all=("${generic[@]}" "${extra[@]}")
for i in "${!all[@]}"; do
  pattern=${all[$i]}
  found=$(grep -rIlE --exclude-dir=.git -e "$pattern" "$out" 2>/dev/null || true)
  if [[ -n $found && $pattern == *'@'* ]]; then
    # Emails: allow example domains, noreply and Kotlin/Compose labels such as this@Foo.
    found=$(grep -rIoE --exclude-dir=.git -e "$pattern" "$out" 2>/dev/null \
      | grep -vE '@(example\.(com|net|org)|other\.example|users\.noreply\.github\.com)$|:this@|:user@|\.github\.io@' \
      | cut -d: -f1 | sort -u || true)
  fi
  if [[ -n $found ]]; then
    hits=$((hits + 1))
    printf 'HIT %s in:\n' "${labels[$i]}" >&2
    printf '  %s\n' ${found//$out\//} >&2
  fi
done

# 2. gitleaks, when it can be fetched (checksum verified) or is already installed.
gitleaks_bin=$(command -v gitleaks || true)
if [[ -z $gitleaks_bin ]]; then
  dir=/tmp/gitleaks-$gitleaks_version
  gitleaks_bin=$dir/gitleaks
  if [[ ! -x $gitleaks_bin ]]; then
    base=https://github.com/gitleaks/gitleaks/releases/download/v$gitleaks_version
    tarball=gitleaks_${gitleaks_version}_linux_x64.tar.gz
    mkdir -p "$dir"
    if curl -fsSL --max-time 60 -o "$dir/$tarball" "$base/$tarball" \
      && curl -fsSL --max-time 30 -o "$dir/checksums.txt" "$base/gitleaks_${gitleaks_version}_checksums.txt" \
      && (cd "$dir" && grep " $tarball\$" checksums.txt | sha256sum -c --quiet -); then
      tar -xzf "$dir/$tarball" -C "$dir" gitleaks
    else
      gitleaks_bin=
    fi
  fi
fi
if [[ -n $gitleaks_bin && -x $gitleaks_bin ]]; then
  config=()
  [[ -f $root/.gitleaks.toml ]] && config=(--config "$root/.gitleaks.toml")
  if "$gitleaks_bin" dir "$out" "${config[@]}" --redact --no-banner --log-level warn; then
    echo 'gitleaks: no leaks'
  else
    hits=$((hits + 1))
    echo 'gitleaks: findings above (values redacted)' >&2
  fi
else
  echo 'gitleaks: not available, grep scan only' >&2
fi

(( hits == 0 )) || fail "$hits scan hit(s); fix them or extend .oss-exclude, then export again"
echo "scan clean: $out"
