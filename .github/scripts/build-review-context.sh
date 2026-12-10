#!/usr/bin/env bash
# Gemini 리뷰에 줄 맥락 파일을 만든다. 설계: docs/decisions/gemini-review.md "3차 보완".
#
# 입력 환경 변수
#   BASE_REF    PR의 base 브랜치 이름 (예: develop). origin/$BASE_REF가 있어야 한다.
#   BEFORE_SHA  (선택) 이번 푸시 직전의 PR 헤드. synchronize 이벤트에서만 있다.
#   HEAD_SHA    (선택) 이번 푸시 뒤의 PR 헤드. 없으면 HEAD. pull_request 체크아웃의 HEAD는 PR과 base를
#               합친 임시 머지 커밋이라, 증분 diff에 base 변경이 섞이지 않게 PR 헤드를 따로 받는다.
#   OUT_DIR     (선택) 결과 폴더. 기본 ./review-context
# 출력 파일 (OUT_DIR 아래)
#   pr_diff.txt          PR 전체 diff (코드·설정 파일만)
#   push_diff.txt        이번 푸시에서 바뀐 부분 (없으면 빈 파일)
#   decisions.txt        PR이 바꾼 docs/decisions/*.md의 끝부분(판정 기록)
#   commits.txt          커밋 제목 목록
set -euo pipefail

: "${BASE_REF:?BASE_REF가 필요하다}"
OUT_DIR="${OUT_DIR:-review-context}"
BEFORE_SHA="${BEFORE_SHA:-}"
HEAD_SHA="${HEAD_SHA:-HEAD}"
mkdir -p "$OUT_DIR"

# Java/Spring 관련 핵심 소스·설정만 보고, 락 파일과 빌드 산출물은 제외한다.
CODE_SPEC=(
  '*.java' '*.kt' '*.yml' '*.yaml' '*.properties' '*.sql' '*.xml' '*.gradle' '*.kts'
  '*.sh' '*.py' # CI 스크립트도 리뷰한다(리뷰가 "스크립트를 볼 수 없어 확인 필요"라고 반복해서 추가)
  ':!gradle.lockfile' ':!**/gradle.lockfile' ':!gradle/wrapper/**' ':!gradlew' ':!gradlew.bat'
  ':!mvnw' ':!mvnw.cmd' ':!.mvn/**' ':!build/**' ':!target/**'
)

# 1) PR 전체 diff
git diff "origin/${BASE_REF}...HEAD" -- "${CODE_SPEC[@]}" > "$OUT_DIR/pr_diff.txt"

# 2) 이번 푸시의 변경: 직전 커밋이 있고 실제로 존재할 때만. opened·강제 푸시로 사라진 경우는 빈 파일.
: > "$OUT_DIR/push_diff.txt"
if [[ -n "$BEFORE_SHA" && ! "$BEFORE_SHA" =~ ^0+$ ]] \
    && git cat-file -e "${BEFORE_SHA}^{commit}" 2>/dev/null \
    && git cat-file -e "${HEAD_SHA}^{commit}" 2>/dev/null; then
  git diff "$BEFORE_SHA" "$HEAD_SHA" -- "${CODE_SPEC[@]}" > "$OUT_DIR/push_diff.txt" || : > "$OUT_DIR/push_diff.txt"
fi

# 3) 판정 기록: 의사결정 기록은 회차가 뒤에 쌓이므로 파일마다 끝부분만 쓴다.
#    한글은 글자당 3바이트라 36,000바이트가 약 12,000자, 전체 72,000바이트가 약 24,000자다.
: > "$OUT_DIR/decisions.txt"
while IFS= read -r f; do
  [[ -f "$f" ]] || continue
  {
    printf '#### %s (끝부분)\n' "$f"
    tail -c 36000 "$f"
    printf '\n\n'
  } >> "$OUT_DIR/decisions.txt"
done < <(git diff --name-only --diff-filter=AM "origin/${BASE_REF}...HEAD" -- 'docs/decisions/*.md')
head -c 72000 "$OUT_DIR/decisions.txt" > "$OUT_DIR/decisions.tmp" && mv "$OUT_DIR/decisions.tmp" "$OUT_DIR/decisions.txt"

# 4) 커밋 제목: 최근 60개, 4,000바이트까지
git log --format='- %s' "origin/${BASE_REF}..HEAD" | head -n 60 | head -c 4000 > "$OUT_DIR/commits.txt" || true

echo "맥락 파일 생성: $OUT_DIR"
wc -c "$OUT_DIR"/*.txt
