"""Gemini로 PR을 리뷰하고 코멘트를 남긴다. 설계: docs/decisions/gemini-review.md "3차 보완".

맥락 파일(build-review-context.sh의 출력)을 읽어 프롬프트를 만든다.
DRY_RUN=1이면 API를 부르지 않고 프롬프트를 PROMPT_OUT(기본 prompt.txt)에 쓰고 끝낸다.
"""
import json
import os
import sys
import urllib.error
import urllib.request

CTX = os.environ.get("OUT_DIR", "review-context")
DIFF_LIMIT = 120_000
PUSH_LIMIT = 25_000


def read(name):
    path = os.path.join(CTX, name)
    if not os.path.exists(path):
        return ""
    with open(path, "r", encoding="utf-8", errors="ignore") as f:
        return f.read()


def build_prompt():
    diff = read("pr_diff.txt")
    push = read("push_diff.txt")
    decisions = read("decisions.txt").strip()
    commits = read("commits.txt").strip()

    if not diff.strip():
        return None

    truncated = len(diff) > DIFF_LIMIT
    diff = diff[:DIFF_LIMIT]
    push = push[:PUSH_LIMIT]

    sections = []
    if commits:
        sections.append(
            "[이 PR의 커밋 제목]\n"
            "('리뷰 반영' 커밋은 이전 리뷰 지적을 이미 처리했다는 뜻이다)\n"
            f"{commits}"
        )
    if decisions:
        sections.append(
            "[의사결정 기록 (PR이 바꾼 docs/decisions 문서의 끝부분)]\n"
            "작성자가 이전 리뷰 지적마다 반영 여부와 근거를 적어 둔 기록이다. 사람이 실제 코드와 테스트로 확인해 쓴 내용이다.\n"
            f"{decisions}"
        )
    if push.strip():
        sections.append(
            "[이번 푸시에서 바뀐 부분 (리뷰 우선 대상)]\n"
            f"```diff\n{push}\n```"
        )
    sections.append(
        "[PR 전체 diff (맥락)]\n"
        + ("※ diff가 길어 일부가 잘렸다. 보이지 않는 코드가 없다고 단정하지 마라.\n" if truncated else "")
        + f"```diff\n{diff}\n```"
    )

    rules = """[리뷰 규칙]
- 위 의사결정 기록에 반영 여부와 근거가 적힌 항목은 다시 지적하지 않는다. 다시 꺼내려면 기록의 근거를 반박하는 새 근거(실행 결과, 공식 문서, 반례)를 제시하고, 어느 기록을 왜 반박하는지 밝힌다.
- '리뷰 반영' 커밋으로 이미 고쳐진 항목은 다시 지적하지 않는다.
- '이번 푸시에서 바뀐 부분'이 있으면 그것을 우선 리뷰한다. 그 밖의 코드는 심각하고 새로운 문제만 지적한다.
- DB·프레임워크 동작을 단정할 때는 근거(버전, 문서, 쿼리)를 함께 쓰고, 확신이 없으면 '확인 필요'라고 표시한다.
- 칭찬이나 단순 요약은 최소화하고, 실제로 수정하거나 고민해 볼 만한 구체적인 개선 포인트와 수정 코드 예시 위주로 답한다."""

    return (
        "당신은 시니어 Java / Spring 백엔드 아키텍트입니다.\n"
        "다음 GitHub Pull Request의 코드 변경사항을 분석하여 실무 관점에서 핵심적인 코드 리뷰를 한국어로 작성해 주세요.\n\n"
        "[중점 리뷰 항목]\n"
        "1. **Spring & JPA/DB 최적화**: @Transactional 범위 및 전파 속성 오류, JPA N+1 문제, 불필요한 더티 체킹/쿼리 발생 여부, 인덱스 누락 가능성\n"
        "2. **동시성 및 예외 처리**: 멀티스레드 환경에서의 동시성 이슈(Race Condition), NPE 가능성, 부적절한 예외 삼키기 및 글로벌 예외 처리 누락\n"
        "3. **보안 및 설정**: SQL Injection, 민감 정보(키/비밀번호) 하드코딩, Spring Security 설정 취약점\n"
        "4. **객체지향 및 가독성**: 계층 간 책임 분리(Controller-Service-Repository), 불변성 유지, 깔끔한 리팩토링 제안\n\n"
        + rules + "\n\n"
        + "\n\n".join(sections)
    )


def call_gemini(prompt, api_key):
    url = f"https://generativelanguage.googleapis.com/v1beta/models/gemini-4-hydrogen:generateContent?key={api_key}"
    payload = json.dumps({
        "contents": [{"parts": [{"text": prompt}]}],
        "generationConfig": {"thinkingConfig": {"thinkingLevel": "HIGH"}},
    }).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=payload,
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=90) as res:
        result = json.loads(res.read().decode("utf-8"))
        return result["candidates"][0]["content"]["parts"][0]["text"]


def main():
    prompt = build_prompt()
    if prompt is None:
        print("리뷰할 Java/Spring 관련 변경 사항이 없어 리뷰를 건너뜁니다.")
        return

    if os.environ.get("DRY_RUN") == "1":
        out = os.environ.get("PROMPT_OUT", "prompt.txt")
        with open(out, "w", encoding="utf-8") as f:
            f.write(prompt)
        print(f"드라이런: 프롬프트 {len(prompt)}자를 {out}에 썼다.")
        return

    free_key = os.environ.get("GEMINI_FREE_API_KEY", "").strip()
    paid_key = os.environ.get("GEMINI_PAID_API_KEY", "").strip()
    review_text = None
    used_tier = ""

    if free_key:
        try:
            review_text = call_gemini(prompt, free_key)
            used_tier = "Free Tier"
        except urllib.error.HTTPError as e:
            print(f"무료 티어 호출 실패 (HTTP {e.code}): {e.reason}. 유료 크레딧 키로 전환을 시도합니다.")
        except Exception as e:
            print(f"무료 티어 호출 중 예외 발생: {e}. 유료 크레딧 키로 전환을 시도합니다.")

    if review_text is None and paid_key:
        review_text = call_gemini(prompt, paid_key)
        used_tier = "Paid Credit"

    if review_text is None:
        raise RuntimeError("사용 가능한 Gemini API 키가 없거나 모든 키 호출에 실패했습니다.")

    gh_url = f"https://api.github.com/repos/{os.environ['REPO']}/issues/{os.environ['PR_NUMBER']}/comments"
    body = f"### 🤖 Gemini 4 Hydrogen 코드 리뷰 (`{used_tier}` · `HIGH`)\n\n{review_text}"
    gh_req = urllib.request.Request(
        gh_url,
        data=json.dumps({"body": body}).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {os.environ['GITHUB_TOKEN']}",
            "Accept": "application/vnd.github.v3+json",
            "Content-Type": "application/json",
        },
    )
    urllib.request.urlopen(gh_req)


if __name__ == "__main__":
    sys.exit(main())
