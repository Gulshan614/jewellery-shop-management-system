#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
exec ./mvnw spring-boot:run -Dspring-boot.run.useTestClasspath=true -Dspring-boot.run.profiles=gateway-sandbox '-Dspring-boot.run.arguments=--spring.config.additional-location=file:./src/test/resources/application-gateway-sandbox.properties --server.address=127.0.0.1 --server.port=8082 --payment.gateway.enabled=false --payment.personal-upi.enabled=true --payment.personal-upi.receiver-file=.local/payment-gateway/demo-receiver.txt --spring.devtools.restart.enabled=false'
