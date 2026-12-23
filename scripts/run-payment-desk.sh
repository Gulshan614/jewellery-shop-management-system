#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
exec ./mvnw spring-boot:run -Dspring-boot.run.useTestClasspath=true -Dspring-boot.run.profiles=gateway-sandbox '-Dspring-boot.run.arguments=--spring.config.additional-location=file:./src/test/resources/application-gateway-sandbox.properties,file:./.local/payment-gateway/jms-gateway.properties --spring.devtools.restart.enabled=false --server.address=127.0.0.1 --server.port=8084 --spring.datasource.url=jdbc:h2:file:./.local/payment-gateway/jms_gateway_sandbox_desk;MODE=MySQL --spring.jpa.hibernate.ddl-auto=update --spring.sql.init.mode=never'
