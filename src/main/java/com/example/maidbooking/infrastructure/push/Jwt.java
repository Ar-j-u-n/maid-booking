package com.example.maidbooking.infrastructure.push;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

/** The little of JSON Web Tokens the push services need: sign a header and claims with RS256 or ES256. */
final class Jwt {

    private Jwt() {
    }

    static String rs256(String headerJson, String claimsJson, PrivateKey key) {
        return sign(headerJson, claimsJson, key, "SHA256withRSA");
    }

    /** ES256 as JWT wants it: the raw R and S values, not the DER the JDK writes by default. */
    static String es256(String headerJson, String claimsJson, PrivateKey key) {
        return sign(headerJson, claimsJson, key, "SHA256withECDSAinP1363Format");
    }

    /** A PKCS#8 private key in PEM ("-----BEGIN PRIVATE KEY-----"), as Firebase and Apple hand them out. */
    static PrivateKey privateKey(String pem, String algorithm) {
        String base64 = pem.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "").replaceAll("\\s", "");
        try {
            return KeyFactory.getInstance(algorithm)
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Not a PKCS#8 " + algorithm + " private key", e);
        }
    }

    private static String sign(String headerJson, String claimsJson, PrivateKey key, String algorithm) {
        String unsigned = encode(headerJson.getBytes(StandardCharsets.UTF_8)) + "."
                + encode(claimsJson.getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance(algorithm);
            signature.initSign(key);
            signature.update(unsigned.getBytes(StandardCharsets.US_ASCII));
            return unsigned + "." + encode(signature.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Can't sign a token with " + algorithm, e);
        }
    }

    static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
