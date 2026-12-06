/**
 * 담당자: 김다윤
 * 날짜: 2026-12-06
 * 기능: Jenkins에 설정된 main 코드를 컴파일하고 로컬 MySQL로 테스트한 뒤 임시 환경파일을 제거합니다.
 */
pipeline {
    agent any

    options {
        skipDefaultCheckout(true)
        disableConcurrentBuilds()
        timeout(time: 30, unit: 'MINUTES')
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
    }

    post {
        always {
            sh 'rm -f .env'
            junit testResults: 'build/test-results/test/*.xml', allowEmptyResults: true
        }
    }
}
