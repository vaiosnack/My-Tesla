# 기본 ProGuard/R8 규칙입니다.
# 릴리스 빌드에서 minify를 켤 경우, org.json 및 AndroidX/Play Services 기본 규칙은
# 라이브러리에 포함된 consumer rules가 처리합니다.
# 이 앱은 리플렉션으로 사용자 정의 클래스를 직렬화하지 않으므로 별도 keep 규칙이 없습니다.
