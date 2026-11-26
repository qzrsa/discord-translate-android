package io.github.qzrsa.dctranslate.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** SHA-256 摘要，用于配置指纹与内容缓存键。 */
public final class Sha256 {

    private Sha256() {
    }

    public static String digestHex(String... parts) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            if (parts != null) {
                for (String p : parts) {
                    if (p != null) md.update(p.getBytes(StandardCharsets.UTF_8));
                    md.update((byte) 0);
                }
            }
            byte[] out = md.digest();
            StringBuilder sb = new StringBuilder(out.length * 2);
            for (byte b : out) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
