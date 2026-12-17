FROM nginx:1.27-alpine

# 几套 nginx 配置，启动时按证书是否存在、有没有域名选一套，之后每 5 分钟检查一次
COPY nginx/app.conf nginx/http.conf nginx/https.conf nginx/https-domain.conf /etc/nginx/docagent/
COPY --chmod=755 nginx/docagent-site.sh /usr/local/bin/docagent-site
COPY --chmod=755 nginx/40-docagent-site.sh /docker-entrypoint.d/

# dist 在开发机上构建好
COPY dist/ /usr/share/nginx/html/
