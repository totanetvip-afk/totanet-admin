import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

public class EncryptSeed {
    public static void main(String[] args) throws Exception {
        byte[] plain = Files.readAllBytes(Paths.get(args[0]));
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        byte[] key = MessageDigest.getInstance("SHA-256")
                .digest("TotaNetAdminSeed|v1|net.tota.admin".getBytes(StandardCharsets.UTF_8));
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] body = cipher.doFinal(plain);
        try (OutputStream out = Files.newOutputStream(Paths.get(args[1]))) {
            out.write(iv.length);
            out.write(iv);
            out.write(body);
        }
        System.out.println("seed encrypted: " + plain.length + " -> " + (1 + iv.length + body.length));
    }
}
