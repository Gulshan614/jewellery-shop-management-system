#!/bin/sh
# Local Jewellery_Shop only. Assumes the personal UPI columns are already installed.
set -eu
cd "$(dirname "$0")/.."
exec java -jar target/jewellery-shop-management-system-0.0.1-SNAPSHOT.jar \
  --spring.config.additional-location=optional:file:./src/main/resources/application-local.properties,file:./.local/payment-postman/runtime.properties \
  --server.address=127.0.0.1 --server.port=8083 \
  --spring.datasource.url=jdbc:mysql://127.0.0.1:3306/Jewellery_Shop \
  --spring.jpa.hibernate.ddl-auto=none --spring.sql.init.mode=never \
  --payment.gateway.enabled=false --payment.personal-upi.enabled=true --payment.personal-upi.receiver-file=.local/payment-gateway/shop-receiver.txt
