package io.phasetwo.service.resource;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Builds RFC 9449 DPoP proofs for tests. */
final class DPoPProofs {

  private static final ObjectMapper MAPPER = new ObjectMapper();
  private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

  private DPoPProofs() {}

  static KeyPair newKeyPair() throws Exception {
    KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
    gen.initialize(2048);
    return gen.generateKeyPair();
  }

  /**
   * A signed DPoP proof for {@code method} and {@code url}. When {@code accessToken} is not null
   * the proof carries its {@code ath} hash, as required when presenting a DPoP-bound token.
   */
  static String proof(KeyPair keyPair, String method, String url, String accessToken)
      throws Exception {
    RSAPublicKey pub = (RSAPublicKey) keyPair.getPublic();
    Map<String, Object> jwk = new LinkedHashMap<>();
    jwk.put("kty", "RSA");
    jwk.put("n", B64.encodeToString(unsigned(pub.getModulus().toByteArray())));
    jwk.put("e", B64.encodeToString(unsigned(pub.getPublicExponent().toByteArray())));

    Map<String, Object> header = new LinkedHashMap<>();
    header.put("typ", "dpop+jwt");
    header.put("alg", "RS256");
    header.put("jwk", jwk);

    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("jti", UUID.randomUUID().toString());
    payload.put("htm", method);
    payload.put("htu", url);
    payload.put("iat", System.currentTimeMillis() / 1000);
    if (accessToken != null) {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(accessToken.getBytes(StandardCharsets.US_ASCII));
      payload.put("ath", B64.encodeToString(hash));
    }

    String signingInput =
        B64.encodeToString(MAPPER.writeValueAsBytes(header))
            + "."
            + B64.encodeToString(MAPPER.writeValueAsBytes(payload));
    Signature signer = Signature.getInstance("SHA256withRSA");
    signer.initSign(keyPair.getPrivate());
    signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
    return signingInput + "." + B64.encodeToString(signer.sign());
  }

  private static byte[] unsigned(byte[] bytes) {
    if (bytes.length > 1 && bytes[0] == 0) {
      byte[] trimmed = new byte[bytes.length - 1];
      System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
      return trimmed;
    }
    return bytes;
  }
}
