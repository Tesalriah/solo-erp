# SOLOERP 이슈와 브랜치

1. GitHub의 **Issues → New issue**에서 작업 유형에 맞는 템플릿을 선택하고 이슈를 작성합니다.
2. 이슈에 번호가 붙으면 오른쪽 **Development → Create a branch**에서 `main`을 기준으로 브랜치를 만듭니다.
3. 작업과 검증을 마치면 `main`을 대상으로 PR을 엽니다. 이 PR로 완료되는 이슈 번호를 본문에 `Closes #12`처럼 적으면, PR을 병합할 때 해당 이슈가 닫힙니다.

## 브랜치 이름

형식은 `<작업 유형>/<GitHub 아이디>/#<이슈 번호>`입니다.

| 작업 유형 | 접두어 | 예시 |
|---|---|---|
| 기능 구현 | `feature` | `feature/Tesalriah/#12` |
| 버그 수정 | `fix` | `fix/Tesalriah/#13` |
| 리팩토링 | `refactor` | `refactor/Tesalriah/#14` |
| 유지보수 작업 | `chore` | `chore/Tesalriah/#15` |
