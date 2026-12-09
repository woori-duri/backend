/**
 * 담당자: 김다윤
 * 날짜: 2026-12-07
 * 기능: GitHub의 main 변경을 감지해 컴파일·테스트 후 SSM으로 EC2에 자동 배포합니다.
 */
pipeline {
    agent any

    // Job SCM의 Branch Specifier는 */main, GitHub Webhook은 /github-webhook/으로 설정합니다.
    triggers { githubPush() }

    parameters {
        booleanParam(name: 'DEPLOY_EC2', defaultValue: true, description: '기본값은 테스트 성공 후 Spring 자동 배포입니다. 수동 검증만 할 때 해제하세요. Spring A 성공 후 Spring B에 순차 배포합니다.')
    }

    options {
        skipDefaultCheckout(true)
        disableConcurrentBuilds()
        timeout(time: 60, unit: 'MINUTES')
    }

    stages {
        stage('코드 가져오기') {
            steps {
                // Pipeline script from SCM의 Branch Specifier를 */main으로 설정합니다.
                checkout scm
            }
        }

        stage('백엔드 컴파일') {
            steps {
                sh '''
                    set -eu
                    chmod +x gradlew
                    ./gradlew --no-daemon compileJava
                '''
            }
        }

        stage('백엔드 테스트') {
            steps {
                // 서비스용 RDS 환경파일이 아닌 로컬 테스트 DB용 Secret file을 사용합니다.
                withCredentials([
                    file(credentialsId: 'wooriduri-local-db-env', variable: 'DB_ENV_FILE')
                ]) {
                    sh '''
                        set +x
                        set -eu
                        umask 077
                        trap 'rm -f .env' EXIT
                        cp "$DB_ENV_FILE" .env
                        chmod 600 .env

                        sed -i -E -e 's/(localhost|127[.]0[.]0[.]1):3307/bank-db:3306/g' -e 's/(localhost|127[.]0[.]0[.]1):3308/pg-db:3306/g' -e 's/(localhost|127[.]0[.]0[.]1):3309/platform-db:3306/g' .env

                        ./gradlew --no-daemon cleanTest test
                    '''
                }
            }
        }
        stage('EC2 배포') {
            when { expression { params.DEPLOY_EC2 } }
            steps {
                script {
                    def revision = sh(script: 'git rev-parse HEAD', returnStdout: true).trim()
                    def mainRevision
                    // SCM checkout credentials are not inherited by shell Git commands.
                    withCredentials([gitUsernamePassword(
                        credentialsId: scm.userRemoteConfigs[0].credentialsId,
                        gitToolName: 'Default'
                    )]) {
                        mainRevision = sh(script: 'git ls-remote origin refs/heads/main', returnStdout: true).trim().tokenize()[0]
                    }
                    if (revision != mainRevision) {
                        error('현재 빌드가 최신 main이 아니므로 배포를 중단합니다.')
                    }
                }
                sh '''
                    set -eu
                    set +x
                    revision=$(git rev-parse HEAD)
                    encoded=$(base64 < scripts/deploy-ec2.sh | tr -d '[:space:]')
                    export AWS_PROFILE=wooriduri AWS_DEFAULT_REGION=ap-northeast-2 AWS_PAGER=
                    for instance_id in i-0045a937b36fb6cc9 i-0ea06b72e3617c5f6; do
                        printf '{"DocumentName":"AWS-RunShellScript","InstanceIds":["%s"],"Parameters":{"commands":["echo %s | base64 -d | bash -s -- %s"],"executionTimeout":["1800"]}}' "$instance_id" "$encoded" "$revision" > ssm-deploy.json
                        command_id=$(aws ssm send-command --cli-input-json file://ssm-deploy.json --query Command.CommandId --output text)
                        echo "SSM deployment command: $command_id"
                        succeeded=false
                        for attempt in $(seq 1 400); do
                            status=$(aws ssm get-command-invocation --command-id "$command_id" --instance-id "$instance_id" --query Status --output text 2>/dev/null) || {
                                sleep 5
                                continue
                            }
                            case "$status" in
                                Success) echo "EC2 deployment succeeded: $instance_id"; succeeded=true; break ;;
                                Pending|InProgress|Delayed) sleep 5 ;;
                                *) echo "EC2 deployment failed: $status. Inspect the SSM command in AWS."; exit 1 ;;
                            esac
                        done
                        if [ "$succeeded" != true ]; then
                            echo "Stopped waiting for $instance_id; check the SSM command before retrying."
                            exit 1
                        fi
                    done
                '''
            }
        }
    }

    post {
        always {
            sh 'rm -f .env ssm-deploy.json'
            junit testResults: 'build/test-results/test/*.xml', allowEmptyResults: true
        }
    }
}
