import java.nio.file.*;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;

// Java 21 source launcher. Keys are kept outside the checkout.
class SignManifest {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("init|sign <absolute path to PKCS8 DER>");
        Path key = Path.of(args[1]);
        if (!key.isAbsolute() || key.getParent().toRealPath().startsWith(Path.of(".").toRealPath()))
            throw new IllegalArgumentException("Use an absolute key path outside the repository");
        if ("init".equals(args[0])) {
            var keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            Files.createFile(key, java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")));
            Files.write(key, keys.getPrivate().getEncoded());
            byte[] encoded = keys.getPublic().getEncoded();
            System.out.println("cleanerRulePublicKey=" + Base64.getEncoder().encodeToString(
                java.util.Arrays.copyOfRange(encoded,encoded.length-32,encoded.length)));
        } else if ("sign".equals(args[0])) {
            var signer = Signature.getInstance("Ed25519");
            signer.initSign(KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(key))));
            signer.update(Files.readAllBytes(Path.of("cleaner-rules/manifest.json")));
            Files.writeString(Path.of("cleaner-rules/manifest.sig"),Base64.getEncoder().encodeToString(signer.sign()));
        } else throw new IllegalArgumentException("Unknown operation");
    }
}
