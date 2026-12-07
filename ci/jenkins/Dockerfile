# 담당자: 김다윤
# 날짜: 2026-12-07
# 기능: 세 레포의 Jenkins 빌드에 필요한 Java·Node·Python·AWS CLI를 제공합니다.
FROM node:22-bookworm-slim AS node
FROM jenkins/jenkins:2.580.3-jdk21

USER root
COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s /usr/local/lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && ln -s /usr/local/lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx \
    && apt-get update \
    && apt-get install -y --no-install-recommends curl unzip python3 python3-venv \
    && python3 -m venv /opt/jenkins-python \
    && /opt/jenkins-python/bin/pip install --no-cache-dir 'PyMySQL[rsa]==1.1.2' 'python-dotenv==1.2.1' \
    && case "$(dpkg --print-architecture)" in \
         arm64) aws_arch=aarch64 ;; \
         amd64) aws_arch=x86_64 ;; \
         *) exit 1 ;; \
       esac \
    && curl -fsSL "https://awscli.amazonaws.com/awscli-exe-linux-${aws_arch}.zip" -o /tmp/awscliv2.zip \
    && unzip -q /tmp/awscliv2.zip -d /tmp \
    && /tmp/aws/install \
    && rm -rf /tmp/aws /tmp/awscliv2.zip /var/lib/apt/lists/*
ENV PATH="/opt/jenkins-python/bin:${PATH}"
USER jenkins
