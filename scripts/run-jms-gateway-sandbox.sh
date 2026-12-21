#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
exec ./mvnw spring-boot:run -Dspring-boot.run.useTestClasspath=true -Dspring-boot.run.profiles=gateway-sandbox '-Dspring-boot.run.arguments=--spring.config.additional-location=file:./src/test/resources/application-gateway-sandbox.properties,file:./.local/payment-gateway/jms-gateway.properties --spring.devtools.restart.enabled=false'
