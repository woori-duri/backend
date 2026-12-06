/**
 * 담당자: 김다윤
 * 날짜: 2026-12-06
 * 기능: main 코드를 컴파일·테스트하고 선택 시 SSM으로 EC2에 배포합니다.
 */
pipeline {
    agent any

    parameters {
        booleanParam(name: 'DEPLOY_EC2', defaultValue: false, description: '테스트 성공 후 Spring EC2에 배포합니다. 컨테이너 교체 중 잠시 중단됩니다.')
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
                    def encoded = readFile('scripts/deploy-ec2.sh').getBytes('UTF-8').encodeBase64().toString()
                    def command = "echo '${encoded}' | base64 -d | bash -s -- '${revision}'"
                    writeFile(file: 'ssm-deploy.json', text: groovy.json.JsonOutput.toJson([
                        DocumentName: 'AWS-RunShellScript',
                        InstanceIds: ['i-0045a937b36fb6cc9'],
                        Parameters: [commands: [command], executionTimeout: ['1800']]
                    ]))
                }
                sh '''
                    set -eu
                    export AWS_PROFILE=wooriduri AWS_DEFAULT_REGION=ap-northeast-2 AWS_PAGER=
                    command_id=$(aws ssm send-command --cli-input-json file://ssm-deploy.json --query Command.CommandId --output text)
                    echo "SSM deployment command: $command_id"
                    for attempt in $(seq 1 400); do
                        status=$(aws ssm get-command-invocation --command-id "$command_id" --instance-id i-0045a937b36fb6cc9 --query Status --output text 2>/dev/null) || {
                            sleep 5
                            continue
                        }
                        case "$status" in
                            Success) echo 'EC2 deployment succeeded'; exit 0 ;;
                            Pending|InProgress|Delayed) sleep 5 ;;
                            *) echo "EC2 deployment failed: $status. Inspect the SSM command in AWS."; exit 1 ;;
                        esac
                    done
                    echo 'Stopped waiting; check the SSM command before retrying.'
                    exit 1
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
