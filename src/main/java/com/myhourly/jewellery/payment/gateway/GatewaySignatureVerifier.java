package com.myhourly.jewellery.payment.gateway;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class GatewaySignatureVerifier {
    static final int MAX_BYTES=32768;
    private final GatewayProperties config;
    public GatewaySignatureVerifier(GatewayProperties config) { this.config=config; }
    public void verify(byte[] body, String header) {
        config.requireEnabled();
        if (body.length > MAX_BYTES || header == null || !header.matches("t=[0-9]{1,12},v1=[a-fA-F0-9]{64}")) reject();
        try {
            String stamp=header.substring(2, header.indexOf(','));
            long timestamp=Long.parseLong(stamp), now=Instant.now().getEpochSecond();
            if (timestamp<now-300 || timestamp>now+300) reject();
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(config.webhookSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((stamp+".").getBytes(StandardCharsets.UTF_8));
            if (!MessageDigest.isEqual(mac.doFinal(body), HexFormat.of().parseHex(header.substring(header.indexOf("v1=")+3)))) reject();
        } catch (java.security.GeneralSecurityException | IllegalArgumentException ex) { reject(); }
    }
    private void reject() { throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid gateway webhook signature"); }
}
