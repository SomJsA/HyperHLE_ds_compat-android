package org.touchhle.android;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.*;

/**
 * Streaming checks of the installed APK. No extraction or game-state writes.
 * Each distribution variant is held to its own resource contract: FULL must
 * carry the canonical IPA and all 35 verified 4x files, DATA the IPA and no
 * textures, UPDATEONLY the shell and neither IPA nor textures. API 21.
 */
final class PackageIntegrityCore {
    private static final String IPA = "assets/touchHLE_bundled/DeadSpace.ipa";
    private static final String ID = "assets/touchHLE_bundled/bundle.id";
    private static final String TEXTURE_ROOT = "assets/touchHLE_textures/";
    private static final String CONTRACT = "assets/resource-contract.tsv";
    private static final long LIMIT = 8L * 1024 * 1024 * 1024;
    private static final String[] CORE_REQUIRED = {
            "AndroidManifest.xml", "classes.dex", CONTRACT,
            "lib/arm64-v8a/libtouchHLE.so", "lib/arm64-v8a/libSDL2.so",
            "lib/arm64-v8a/libc++_shared.so", "lib/arm64-v8a/libdsfsr3bridge.so",
            "assets/touchHLE_default_options.txt",
            "assets/overlay/TitleChinese.ttf", "assets/overlay/StoryChinese.ttf",
            "assets/overlay/ChapterEnglish.ttf", "assets/overlay/subtitles-original.json"};

    static final class Result {
        final String apkSha256; final int files; final long bytes;
        Result(String sha, int files, long bytes) { this.apkSha256=sha; this.files=files; this.bytes=bytes; }
    }
    static final class Failure extends IOException {
        final String apkSha256, member;
        Failure(String sha,String member,String reason) { super(reason); this.apkSha256=sha;this.member=member; }
    }
    private PackageIntegrityCore() { }
    private static void interrupted() throws InterruptedIOException {
        if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Check cancelled");
    }
    private static MessageDigest sha() throws IOException {
        try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    private static String hex(byte[] bytes) {
        char[] chars=new char[bytes.length*2];String alphabet="0123456789abcdef";
        for(int i=0;i<bytes.length;i++){chars[2*i]=alphabet.charAt((bytes[i]&255)>>>4);chars[2*i+1]=alphabet.charAt(bytes[i]&15);}
        return new String(chars);
    }
    static String hash(File file) throws IOException {
        MessageDigest digest=sha();byte[] buffer=new byte[65536];
        try(InputStream in=new FileInputStream(file)) {
            int count;while((count=in.read(buffer))!=-1){interrupted();digest.update(buffer,0,count);}
        }
        return hex(digest.digest());
    }

    /**
     * @param variant FULL, DATA or UPDATEONLY
     * @param contract canonical contract matching the packaged manifest
     */
    static Result verify(File apk, String variant, ResourceContract contract) throws IOException {
        String apkSha=hash(apk);Set<String> seen=new HashSet<>();int files=0;long total=0;
        if (!("FULL".equals(variant) || "DATA".equals(variant) || "UPDATEONLY".equals(variant))) {
            throw new Failure(apkSha, "variant", "Unknown package variant");
        }
        boolean bundledGame = "FULL".equals(variant) || "DATA".equals(variant);
        boolean bundledTextures = "FULL".equals(variant);
        if (contract == null) {
            throw new Failure(apkSha, CONTRACT, "Canonical resource contract is unavailable");
        }
        String expectedGame = contract.gameSha256;
        try(ZipFile zip=new ZipFile(apk)) {
            ZipEntry id=zip.getEntry(ID);
            if (bundledGame) {
                if(id==null||id.getSize()<1||id.getSize()>128)throw new Failure(apkSha,ID,"Missing or invalid bundled resource fingerprint");
                ByteArrayOutputStream marker=new ByteArrayOutputStream();
                try(InputStream in=zip.getInputStream(id)){int b;while((b=in.read())!=-1){if(marker.size()>=128)throw new Failure(apkSha,ID,"Oversized resource fingerprint");marker.write(b);}}
                String expected=new String(marker.toByteArray(),StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
                if(!expectedGame.equals(expected))throw new Failure(apkSha,ID,"Bundled IPA marker differs from the canonical contract");
            } else if (id != null) {
                throw new Failure(apkSha, ID, "UPDATEONLY must not carry the bundled IPA fingerprint");
            }
            Enumeration<? extends ZipEntry> entries=zip.entries();byte[] buffer=new byte[65536];
            int textureFiles=0;boolean contractSeen=false;
            while(entries.hasMoreElements()) {
                interrupted();ZipEntry entry=entries.nextElement();String name=entry.getName();
                if(!seen.add(name)||seen.size()>50000)throw new Failure(apkSha,name,"Duplicate or excessive archive entries");
                if(entry.isDirectory())continue;
                if(name.startsWith("assets/touchHLE_bundled/")&&!bundledGame&&!ID.equals(name))
                    throw new Failure(apkSha,name,"UPDATEONLY must not bundle assets/touchHLE_bundled");
                boolean texture=name.startsWith(TEXTURE_ROOT);
                ResourceContract.Entry textureEntry=null;
                if(texture){
                    if(!bundledTextures)throw new Failure(apkSha,name,"This variant must not carry 4x texture assets");
                    textureEntry=contract.textures.get(name.substring(TEXTURE_ROOT.length()));
                    if(textureEntry==null||entry.getSize()!=textureEntry.size)
                        throw new Failure(apkSha,name,"Texture member is not in the canonical manifest or has wrong size");
                    textureFiles++;
                }
                if(entry.getSize()<0||entry.getSize()>LIMIT||total>LIMIT-entry.getSize())throw new Failure(apkSha,name,"Invalid archive member size");
                CRC32 crc=new CRC32();
                MessageDigest ipa=IPA.equals(name)?sha():null;
                MessageDigest textureDigest=textureEntry!=null?sha():null;
                ByteArrayOutputStream contractBytes=CONTRACT.equals(name)?new ByteArrayOutputStream():null;
                long size=0;
                try(InputStream in=zip.getInputStream(entry)) {
                    int count;while((count=in.read(buffer))!=-1) {
                        interrupted();size+=count;
                        if(size>entry.getSize())throw new Failure(apkSha,name,"Archive member exceeds its declared size");
                        crc.update(buffer,0,count);
                        if(ipa!=null)ipa.update(buffer,0,count);
                        if(textureDigest!=null)textureDigest.update(buffer,0,count);
                        if(contractBytes!=null){
                            if(size>1024*1024)throw new Failure(apkSha,name,"Oversized packaged resource contract");
                            contractBytes.write(buffer,0,count);
                        }
                    }
                } catch(ZipException e){throw new Failure(apkSha,name,"Archive data cannot be decoded: "+e.getMessage());}
                if(size!=entry.getSize()||entry.getCrc()<0||crc.getValue()!=entry.getCrc())
                    throw new Failure(apkSha,name,"CRC/length mismatch: expected "+entry.getCrc()+" / "+entry.getSize()+", read "+crc.getValue()+" / "+size);
                if(ipa!=null&&!expectedGame.equals(hex(ipa.digest())))throw new Failure(apkSha,name,"Bundled IPA SHA-256 mismatch");
                if(textureDigest!=null&&!textureEntry.sha256.equals(hex(textureDigest.digest())))
                    throw new Failure(apkSha,name,"Bundled 4x texture SHA-256 mismatch");
                if(contractBytes!=null){
                    byte[] bytes=contractBytes.toByteArray();
                    String actual=hex(sha().digest(bytes));
                    if(!contract.sourceSha256.equals(actual))
                        throw new Failure(apkSha,name,"Packaged resource contract SHA-256 mismatch");
                    contractSeen=true;
                }
                files++;total+=size;
            }
            for(String required:CORE_REQUIRED)if(!seen.contains(required))throw new Failure(apkSha,required,"Required package resource is missing");
            if(bundledGame){
                if(!seen.contains(IPA))throw new Failure(apkSha,IPA,"Bundled game IPA is missing for "+variant);
                if(!seen.contains(ID))throw new Failure(apkSha,ID,"Bundled IPA fingerprint is missing");
            }
            if(bundledTextures&&textureFiles!=contract.textures.size())
                throw new Failure(apkSha,TEXTURE_ROOT,"Bundled 4x texture set is incomplete: "+textureFiles+"/"+contract.textures.size());
            if(!contractSeen)throw new Failure(apkSha,CONTRACT,"Packaged resource contract is missing");
        }catch(ZipException e){throw new Failure(apkSha,"APK","Cannot read archive: "+e.getMessage());}
        return new Result(apkSha,files,total);
    }
}
