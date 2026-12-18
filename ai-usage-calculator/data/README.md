# 사용량 기록

usage-history.jsonl은 사용량 화면이 GitHub에서 직접 읽는 누적 기록입니다. 기존 줄을 보존하고 새 측정값만 한 줄씩 추가합니다. 이 폴더에는 웹 빌드에 필요한 파일을 넣지 않습니다.

웹 변경은 GitHub Actions의 Web publish가 확인합니다. 운영 배포는 web-production 브랜치만 사용하며 데이터·문서 단독 변경은 전송하지 않습니다.
