import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.zip.*;
import com.android.tools.build.apkzlib.zip.*;
import com.android.tools.build.apkzlib.sign.*;

/** Preserve the loader's nested-zip links instead of duplicating the full original's entries. */
public final class RepackSingleApk {
    public static void main(String[] args) throws Exception {
        Path original=Path.of(args[0]),modified=Path.of(args[1]),output=Path.of(args[2]);
        Files.deleteIfExists(output);
        char[] password=System.getenv("FOXTOK_APK_PASSWORD").toCharArray();
        KeyStore store=KeyStore.getInstance("PKCS12");
        try(InputStream in=Files.newInputStream(Path.of(args[3]))){store.load(in,password);}
        KeyStore.PrivateKeyEntry key=(KeyStore.PrivateKeyEntry)store.getEntry("foxtok",new KeyStore.PasswordProtection(password));
        ZFileOptions options=new ZFileOptions().setAlignmentRule(AlignmentRules.compose(
            AlignmentRules.constantForSuffix(".so",4096),
            AlignmentRules.constantForSuffix("assets/lspatch/origin.apk",4096)));
        try(ZFile dst=ZFile.openReadWrite(output.toFile(),options);
            NestedZip nested=dst.addNestedZip(ignored->"assets/lspatch/origin.apk",original.toFile(),false);
            ZipFile source=new ZipFile(original.toFile());ZipFile edited=new ZipFile(modified.toFile())) {
            new SigningExtension(SigningOptions.builder().setMinSdkVersion(28).setV2SigningEnabled(true)
                .setCertificates((X509Certificate[])key.getCertificateChain()).setKey(key.getPrivateKey()).build()).register(dst);
            var entries=edited.entries();
            while(entries.hasMoreElements()) {
                ZipEntry e=entries.nextElement();String name=e.getName();
                if(name.equals("assets/lspatch/origin.apk"))continue;
                ZipEntry old=source.getEntry(name);
                if(old!=null && old.getCrc()==e.getCrc() && old.getSize()==e.getSize() && old.getMethod()==e.getMethod())
                    nested.addFileLink(name,name);
                else try(InputStream in=edited.getInputStream(e)){dst.add(name,in,e.getMethod()!=ZipEntry.STORED);}
            }
            dst.realign();
        }
    }
}
