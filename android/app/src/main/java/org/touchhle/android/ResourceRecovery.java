package org.touchhle.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Android glue around the verified resource store: legacy extraction
 * migration, status reporting, signed old-APK import and bilingual recovery.
 */
final class ResourceRecovery {
    private static final String TAG = "touchHLE";
    static final String HOST_PACKAGE = "org.touchhle.android.somjs";
    static final AtomicBoolean BUSY = new AtomicBoolean();
    private static volatile ResourceContract cachedContract;

    private ResourceRecovery() {}

    static final class Status {
        boolean gamePersisted, gameCorrupt, gameBundled;
        boolean texturesPersisted, texturesCorrupt, texturesBundled;
        boolean hdSelected, markerSelected, ready;
        int markerTier;
    }

    static ResourceContract contract(Context context) throws IOException {
        ResourceContract current = cachedContract;
        if (current != null && BuildConfig.RESOURCE_CONTRACT_SHA256.equalsIgnoreCase(current.sourceSha256)) {
            return current;
        }
        byte[] bytes = ResourceContract.readBounded(
                context.getAssets().open(ResourceContract.ASSET_NAME), 1024 * 1024);
        String actual = ResourceDigest.hex(ResourceDigest.sha256().digest(bytes));
        if (!actual.equalsIgnoreCase(BuildConfig.RESOURCE_CONTRACT_SHA256)) {
            throw new IOException("Packaged resource contract SHA-256 differs from BuildConfig");
        }
        current = ResourceContract.parse(bytes);
        cachedContract = current;
        return current;
    }

    static ResourceStoreCore store(Context context) throws IOException {
        return new ResourceStoreCore(context.getFilesDir());
    }

    private static List<File> legacyBases(Context context) {
        LinkedHashSet<File> bases = new LinkedHashSet<>();
        File external = context.getExternalFilesDir(null);
        if (external != null) bases.add(external);
        File documents = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        if (documents != null) bases.add(new File(documents, "DeadSpace IOS移植"));
        try {
            File selected = RuntimeStorage.dataBase(context);
            if (selected != null && selected.isAbsolute()) bases.add(selected);
        } catch (RuntimeException ignored) {
            // The status UI will report a storage configuration problem separately.
        }
        return new ArrayList<>(bases);
    }

    private static List<File> legacyGameCandidates(Context context, ResourceContract contract) {
        List<File> result = new ArrayList<>();
        for (File base : legacyBases(context)) {
            result.add(new File(new File(new File(base, "touchHLE_bundled_cache"), contract.gameSha256), contract.gameName));
            result.add(new File(new File(base, "touchHLE_apps"), contract.gameName));
        }
        return result;
    }

    private static List<File> legacyTextureCandidates(Context context) {
        List<File> result = new ArrayList<>();
        for (File base : legacyBases(context)) {
            result.add(new File(new File(base, "touchHLE_textures"), "4x"));
        }
        return result;
    }

    /** Background pass: only migrates already-extracted, manifest-verified legacy resources. */
    static void maintain(Context context) {
        try {
            ResourceContract contract = contract(context);
            ResourceStoreCore store = store(context);
            // Resident maintenance is deliberately low-cost: full integrity is
            // verified on Play. Only discover legacy extraction when the
            // protected copy is not present yet.
            if (!store.hasPublishedGame(contract)) {
                for (File candidate : legacyGameCandidates(context, contract)) {
                    if (!candidate.exists()) continue;
                    if (store.inspectGameSource(contract, candidate) != ResourceStoreCore.SourceState.VALID) continue;
                    try {
                        final File source = candidate;
                        ResourceStoreCore.PublishResult result = store.publishGame(contract, "legacy-cache", () -> new FileInputStream(source));
                        Log.i(TAG, "[DSresources] migrated game variant=" + BuildConfig.PACKAGE_VARIANT
                                + " reused=" + result.reused + " from=" + source.getAbsolutePath()
                                + " path=" + result.path);
                        break;
                    } catch (IOException error) {
                        Log.w(TAG, "[DSresources] legacy game migration deferred: " + error.getMessage());
                    }
                }
            }
            if (!store.hasPublishedTextures(contract)) {
                for (File candidate : legacyTextureCandidates(context)) {
                    if (!candidate.exists()) continue;
                    ResourceStoreCore.Inspection inspection = store.inspectTextureSource(contract, candidate);
                    if (!inspection.valid()) {
                        Log.w(TAG, "[DSresources] legacy textures not migrated: " + inspection.describe());
                        continue;
                    }
                    try {
                        final File source = candidate;
                        ResourceStoreCore.PublishResult result = store.publishTextures(contract, "legacy-cache",
                                name -> new FileInputStream(new File(source, name)));
                        Log.i(TAG, "[DSresources] migrated textures variant=" + BuildConfig.PACKAGE_VARIANT
                                + " reused=" + result.reused + " from=" + source.getAbsolutePath()
                                + " path=" + result.path + " files=" + contract.textures.size()
                                + " bytes=" + contract.textureBytes);
                        break;
                    } catch (IOException error) {
                        Log.w(TAG, "[DSresources] legacy texture migration deferred: " + error.getMessage());
                    }
                }
            }
        } catch (Exception error) {
            Log.w(TAG, "[DSresources] background maintenance failed: " + error, error);
        }
    }

    static File ensureGame(Context context, ResourceContract contract, ResourceStoreCore store) throws IOException {
        long started = System.nanoTime();
        ResourceStoreCore.Inspection published = store.inspectPublishedGame(contract);
        if (published.valid()) {
            Log.i(TAG, "[DSresources] game verified variant=" + BuildConfig.PACKAGE_VARIANT
                    + " verification=" + (published.fromCache ? "metadata-cache" : "full-sha256")
                    + " elapsedMs=" + ((System.nanoTime() - started) / 1000000L)
                    + " reused=true path=" + published.path + " sha256=" + contract.gameSha256
                    + " bytes=" + contract.gameSize);
            return published.path;
        }
        List<String> damaged = new ArrayList<>();
        if (published.state == ResourceStoreCore.SourceState.CORRUPT) {
            damaged.add("managed:" + published.affected());
            Log.w(TAG, "[DSresources] managed game is invalid: " + published.describe());
        }
        for (File candidate : legacyGameCandidates(context, contract)) {
            if (!candidate.exists()) continue;
            ResourceStoreCore.SourceState state = store.inspectGameSource(contract, candidate);
            if (state == ResourceStoreCore.SourceState.VALID) {
                try {
                    final File source = candidate;
                    ResourceStoreCore.PublishResult result = store.publishGame(contract, "legacy-cache",
                            () -> new FileInputStream(source));
                    Log.i(TAG, "[DSresources] game verified variant=" + BuildConfig.PACKAGE_VARIANT
                            + " verification=" + (result.reused ? "metadata-cache" : "full-sha256")
                            + " elapsedMs=" + ((System.nanoTime() - started) / 1000000L)
                            + " reused=" + result.reused + " migratedFrom=" + source.getAbsolutePath()
                            + " path=" + result.path + " sha256=" + contract.gameSha256);
                    return result.path;
                } catch (InterruptedIOException interrupted) {
                    throw interrupted;
                } catch (IOException error) {
                    damaged.add(candidate.getAbsolutePath() + ": " + error.getMessage());
                    Log.w(TAG, "[DSresources] verified legacy game could not be reused: " + error);
                }
            } else if (state == ResourceStoreCore.SourceState.CORRUPT) {
                damaged.add(candidate.getAbsolutePath());
                Log.w(TAG, "[DSresources] legacy game failed verification: " + candidate.getAbsolutePath());
            }
        }
        if (BuildConfig.BUNDLED_GAME_RESOURCES) {
            try {
                final android.content.res.AssetManager assets = context.getAssets();
                String expected = readSmallText(assets.open("touchHLE_bundled/bundle.id"), 128)
                        .trim().toLowerCase(Locale.ROOT);
                if (!contract.gameSha256.equals(expected)) {
                    throw new IOException("Bundled bundle.id differs from the canonical contract");
                }
                ResourceStoreCore.PublishResult result = store.publishGame(contract, "bundled-apk",
                        () -> assets.open("touchHLE_bundled/DeadSpace.ipa"));
                Log.i(TAG, "[DSresources] game verified variant=" + BuildConfig.PACKAGE_VARIANT
                        + " verification=" + (result.reused ? "metadata-cache" : "full-sha256")
                        + " elapsedMs=" + ((System.nanoTime() - started) / 1000000L)
                        + " reused=" + result.reused + " preparedFrom=bundled-apk path=" + result.path
                        + " sha256=" + contract.gameSha256 + " bytes=" + contract.gameSize);
                return result.path;
            } catch (InterruptedIOException interrupted) {
                throw interrupted;
            } catch (ResourceException error) {
                throw error;
            } catch (IOException error) {
                throw new ResourceException(ResourceException.Kind.GAME_CORRUPT,
                        "Bundled game could not be prepared: " + error.getMessage(), damaged, error);
            }
        }
        if (published.state == ResourceStoreCore.SourceState.CORRUPT || !damaged.isEmpty()) {
            throw new ResourceException(ResourceException.Kind.GAME_CORRUPT,
                    "Stored original game data is missing, truncated or differs from SHA-256", damaged);
        }
        throw new ResourceException(ResourceException.Kind.GAME_MISSING,
                "No verified original 1.3.34 game data is available on this device");
    }

    static File ensureTextures(Context context, ResourceContract contract, ResourceStoreCore store) throws IOException {
        long started = System.nanoTime();
        ResourceStoreCore.Inspection published = store.inspectPublishedTextures(contract);
        if (published.valid()) {
            Log.i(TAG, "[DSresources] textures verified variant=" + BuildConfig.PACKAGE_VARIANT
                    + " verification=" + (published.fromCache ? "metadata-cache" : "full-sha256")
                    + " elapsedMs=" + ((System.nanoTime() - started) / 1000000L)
                    + " reused=true path=" + published.path + " files=" + contract.textures.size()
                    + " bytes=" + contract.textureBytes + " set=" + contract.textureSetId);
            issueHandoffQuietly(store, contract, published.path);
            return published.path;
        }
        List<String> damaged = new ArrayList<>();
        if (published.state == ResourceStoreCore.SourceState.CORRUPT) {
            damaged.add("managed:" + published.affected());
            Log.w(TAG, "[DSresources] managed textures are invalid: " + published.describe());
        }
        for (File candidate : legacyTextureCandidates(context)) {
            if (!candidate.exists()) continue;
            ResourceStoreCore.Inspection inspection = store.inspectTextureSource(contract, candidate);
            if (inspection.valid()) {
                try {
                    final File source = candidate;
                    ResourceStoreCore.PublishResult result = store.publishTextures(contract, "legacy-cache",
                            name -> new FileInputStream(new File(source, name)));
                    Log.i(TAG, "[DSresources] textures verified variant=" + BuildConfig.PACKAGE_VARIANT
                            + " verification=" + (result.reused ? "metadata-cache" : "full-sha256")
                            + " elapsedMs=" + ((System.nanoTime() - started) / 1000000L)
                            + " reused=" + result.reused + " migratedFrom=" + source.getAbsolutePath()
                            + " path=" + result.path + " files=" + contract.textures.size()
                            + " bytes=" + contract.textureBytes);
                    issueHandoffQuietly(store, contract, result.path);
                    return result.path;
                } catch (InterruptedIOException interrupted) {
                    throw interrupted;
                } catch (IOException error) {
                    damaged.add(candidate.getAbsolutePath() + ": " + error.getMessage());
                }
            } else {
                damaged.add(candidate.getAbsolutePath() + " " + inspection.describe());
                Log.w(TAG, "[DSresources] legacy textures failed verification: " + inspection.describe());
            }
        }
        if (BuildConfig.BUNDLED_TEXTURES) {
            try {
                final android.content.res.AssetManager assets = context.getAssets();
                ResourceStoreCore.PublishResult result = store.publishTextures(contract, "bundled-hd-assets",
                        name -> assets.open("touchHLE_textures/" + name));
                Log.i(TAG, "[DSresources] textures verified variant=" + BuildConfig.PACKAGE_VARIANT
                        + " verification=" + (result.reused ? "metadata-cache" : "full-sha256")
                        + " elapsedMs=" + ((System.nanoTime() - started) / 1000000L)
                        + " reused=" + result.reused + " preparedFrom=bundled-hd-assets path=" + result.path
                        + " files=" + contract.textures.size() + " bytes=" + contract.textureBytes);
                issueHandoffQuietly(store, contract, result.path);
                return result.path;
            } catch (InterruptedIOException interrupted) {
                throw interrupted;
            } catch (ResourceException error) {
                throw error;
            } catch (IOException error) {
                throw new ResourceException(ResourceException.Kind.TEXTURES_CORRUPT,
                        "Bundled 4x textures could not be prepared: " + error.getMessage(), damaged, error);
            }
        }
        if (published.state == ResourceStoreCore.SourceState.CORRUPT || !damaged.isEmpty()) {
            throw new ResourceException(ResourceException.Kind.TEXTURES_CORRUPT,
                    "The selected 4x texture pack is incomplete or differs from the canonical manifest", damaged);
        }
        throw new ResourceException(ResourceException.Kind.TEXTURES_MISSING,
                "No verified 4x texture pack is available; this shell does not bundle HD textures");
    }

    private static void issueHandoffQuietly(ResourceStoreCore store, ResourceContract contract, File path) {
        try {
            store.issueTextureHandoff(contract, path);
        } catch (IOException error) {
            Log.w(TAG, "[DSresources] one-launch texture handoff unavailable; game process will verify: "
                    + error.getMessage());
        }
    }

    /** Called by the :game process. Reuses the launcher's fully verified path once if unchanged. */
    static File ensureTexturesForRuntime(Context context, ResourceContract contract,
                                         ResourceStoreCore store) throws IOException {
        long started = System.nanoTime();
        File handedOff = store.consumeTextureHandoff(contract);
        if (handedOff != null) {
            Log.i(TAG, "[DSresources] textures verified variant=" + BuildConfig.PACKAGE_VARIANT
                    + " verification=launcher-handoff elapsedMs="
                    + ((System.nanoTime() - started) / 1000000L) + " reused=true path=" + handedOff
                    + " files=" + contract.textures.size() + " bytes=" + contract.textureBytes);
            return handedOff;
        }
        Log.i(TAG, "[DSresources] launcher handoff absent or stale; running full texture verification in game process");
        return ensureTextures(context, contract, store);
    }

    static Status status(Context context) throws IOException {
        ResourceContract contract = contract(context);
        ResourceStoreCore store = store(context);
        Status status = new Status();
        status.gameBundled = BuildConfig.BUNDLED_GAME_RESOURCES;
        status.texturesBundled = BuildConfig.BUNDLED_TEXTURES;
        // Low-cost status only stats the protected files. Full hashes run on Play.
        status.gamePersisted = store.hasPublishedGame(contract);
        status.texturesPersisted = store.hasPublishedTextures(contract);
        SharedPreferences prefs = context.getSharedPreferences(LauncherActivity.PREFS, Context.MODE_PRIVATE);
        status.hdSelected = prefs.getBoolean(LauncherActivity.KEY_TEXTURES, BuildConfig.BUNDLED_TEXTURES);
        int marker = prefs.getInt(MarkerTextures.KEY, 0);
        status.markerSelected = marker > 0 && MarkerTextures.tier(context.getFilesDir(), marker) != null;
        status.markerTier = status.markerSelected ? marker : 0;
        boolean gameReady = status.gamePersisted || status.gameBundled;
        boolean textureReady = !status.hdSelected || status.texturesBundled || status.texturesPersisted || status.markerSelected;
        status.ready = gameReady && textureReady;
        return status;
    }

    static String banner(Status status) {
        String variant = BuildConfig.PACKAGE_VARIANT;
        if (!status.ready) {
            StringBuilder missing = new StringBuilder();
            if (!status.gamePersisted && !status.gameBundled) {
                missing.append(LauncherLanguage.text("原版游戏数据（IPA）", "original game data (IPA)"));
            }
            if (status.hdSelected && !status.texturesBundled && !status.texturesPersisted && !status.markerSelected) {
                if (missing.length() > 0) missing.append(" + ");
                missing.append(LauncherLanguage.text("4× 高清纹理", "4x HD textures"));
            }
            if (missing.length() == 0) missing.append(LauncherLanguage.text("所需资源", "required resources"));
            return LauncherLanguage.text(
                    variant + " · 缺少" + missing + "。点按查看恢复选项：导入旧版 APK，或安装 DATA / FULL。",
                    variant + " is missing " + missing + ". Tap for recovery: import an old APK, or install DATA / FULL.");
        }
        String game = status.gamePersisted
                ? LauncherLanguage.text("受管本地游戏数据已就绪（启动时校验）", "managed local game data ready (verified on Play)")
                : LauncherLanguage.text("内置游戏首次启动时校验展开", "bundled game verified on first launch");
        String textures;
        if (status.markerSelected) textures = "vandal.marker · " + status.markerTier + "×";
        else if (!status.hdSelected) textures = LauncherLanguage.text("原版纹理", "original textures");
        else if (status.texturesPersisted) textures = LauncherLanguage.text("受管 4× 纹理已就绪（启动时校验）", "managed 4x textures ready (verified on Play)");
        else textures = LauncherLanguage.text("内置 4× 纹理首次启动时校验展开", "bundled 4x textures verified on first launch");
        return variant + " · " + game + " · " + textures;
    }

    static String localizedError(IOException error) {
        String affected = "";
        String kind = "IO";
        if (error instanceof ResourceException) {
            ResourceException failure = (ResourceException) error;
            kind = failure.kind.name();
            if (!failure.affected.isEmpty()) {
                String shown = failure.affected.toString();
                if (shown.length() > 700) shown = shown.substring(0, 700) + "…";
                affected = LauncherLanguage.text("\n\n受影响项：", "\n\nAffected items: ") + shown;
            }
            switch (failure.kind) {
                case GAME_MISSING:
                    return LauncherLanguage.text(
                            "缺少已校验的原版游戏数据（Dead Space 1.3.34 原 IPA）。游戏不会启动；存档、设置和已有资源未被改动。UPDATEONLY 不含游戏本体，需要复用旧版已提取且通过校验的数据，或从你明确选择的旧版 DATA/HD APK 导入。\n若旧版 APK 已被系统更新替换，且旧版本从未提取过游戏数据，则无法从已被替换的 APK 中恢复：请安装 DATA 或 FULL 完整包，或选择仍保留的旧版 APK 文件。",
                            "Verified original game data (Dead Space 1.3.34 IPA) is missing. The game was not started; saves, settings and existing resources were not modified. UPDATEONLY has no bundled game and needs verified data extracted by an older version, or an import from an old DATA/HD APK you explicitly select.\nIf the system already replaced the old APK and that version never extracted its game data, recovery from the replaced APK is impossible: install DATA or FULL, or select an old APK file you still have.")
                            + affected;
                case GAME_CORRUPT:
                    return LauncherLanguage.text(
                            "已校验的原版游戏数据缺失、损坏或哈希不符。游戏拒绝启动；上一份有效资源（如有）、应用数据、设置和存档均未被覆盖。可重试：FULL/DATA 会从当前安装包重新校验并准备；UPDATEONLY 需要导入保留的旧版 DATA/HD APK，或安装 DATA/FULL。\n若旧 APK 已被系统替换且旧版本从未提取过游戏数据，则无法从被替换的 APK 中恢复。",
                            "Stored original game data is missing, damaged or fails its SHA-256 check. Launch was refused; any previous valid resource, app data, settings and saves were left intact. Retry: FULL/DATA can rebuild from the installed package; UPDATEONLY needs an old DATA/HD APK you still have, or install DATA/FULL.\nIf the system replaced the old APK and it never extracted the game data, recovery from that replaced APK is impossible.")
                            + affected + "\n\n" + failure.getMessage();
                case TEXTURES_MISSING:
                    return LauncherLanguage.text(
                            "当前选择使用 4× 高清纹理，但没有找到经清单核实的纹理包。游戏不会启动，存档、设置和原有资源保持不变。可在“纹理”菜单改用原版，或点“导入旧版 APK…”选择旧 HD APK 以校验并恢复 34 张 PNG 与 PACK.json，或安装 FULL/DATA 完整包。\n若旧 APK 已被系统替换且旧版本从未提取过纹理，则无法从被替换的 APK 中恢复。",
                            "The selected texture source is 4x HD, but no manifest-verified texture pack was found. The game was not started; saves, settings and existing resources are unchanged. Choose Original in the Textures menu, or tap Import old APK to verify and recover the 34 PNGs plus PACK.json from an old HD APK, or install FULL/DATA.\nIf the system already replaced the old APK and it never extracted its textures, recovery from that replaced APK is impossible.")
                            + affected;
                case TEXTURES_CORRUPT:
                    return LauncherLanguage.text(
                            "已选择的 4× 高清纹理不完整或哈希不符。游戏拒绝启动，上一份有效资源和应用数据未被覆盖。请重试，或导入保留的旧 HD APK 重新校验导入，或安装 FULL/DATA；也可在“纹理”菜单改用原版后再启动。\n若旧 APK 已被系统替换且旧版本从未提取过纹理，则无法从被替换的 APK 中恢复。",
                            "The selected 4x HD texture pack is incomplete or fails verification. Launch was refused; any previous valid resources and app data were untouched. Retry, import a retained old HD APK, install FULL/DATA, or choose Original in the Textures menu.\nIf the system already replaced the old APK and it never extracted its textures, recovery from that replaced APK is impossible.")
                            + affected + "\n\n" + failure.getMessage();
                case INVALID_SOURCE:
                    return LauncherLanguage.text(
                            "所选旧版 APK 不可用于恢复：它必须带有与本应用相同的签名，并包含合规的原 IPA 或经清单核实的 4× 纹理。现有资源和设置保持不变。请选择官方旧版 DATA 或 HD APK，或安装 DATA / FULL 完整包。",
                            "The selected old APK cannot be used: it must carry the same signing certificate as this app and contain the canonical IPA or the manifest-verified 4x texture pack. Existing resources and settings are unchanged. Choose an official old DATA or HD APK, or install DATA / FULL.")
                            + affected + "\n\n" + failure.getMessage();
                case SPACE:
                    return LauncherLanguage.text(
                            "可用存储空间不足，无法安全导入或迁移资源。现有资源和设置保持不变，请腾出空间后重试。",
                            "There is not enough free storage to import or migrate resources safely. Existing resources and settings are unchanged; free some space and retry.")
                            + "\n\n" + failure.getMessage();
                case CANCELLED:
                    return LauncherLanguage.text(
                            "资源校验或导入已取消。先前有效的资源保持不变。",
                            "Resource verification or import was cancelled. Previously valid resources were left unchanged.")
                            + "\n\n" + failure.getMessage();
                default:
                    break;
            }
        }
        return LauncherLanguage.text(
                "安装包或资源校验失败，游戏未启动。现有存档、设置和先前有效的资源保持不变。可重试、导入保留的旧版 APK，或安装/重新下载 DATA 或 FULL 完整包覆盖安装。",
                "Package or resource verification failed and the game was not started. Saves, settings and previously valid resources were left unchanged. Retry, import a retained old APK, or install/download DATA or FULL over this installation.")
                + affected + "\n\n" + (error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage());
    }

    static void openReleases(Activity activity) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW,
                    Uri.parse(GithubUpdates.PROJECT_URL + "/releases/latest")));
        } catch (ActivityNotFoundException error) {
            Toast.makeText(activity, LauncherLanguage.text("没有可用的浏览器。请访问项目的 Releases 页面下载 DATA 或 FULL。",
                    "No browser is available. Visit the project Releases page to download DATA or FULL."), Toast.LENGTH_LONG).show();
        }
    }

    static void showFailure(final Activity activity, IOException error, String report) {
        String message = localizedError(error) + (report == null || report.isEmpty() ? "" : "\n\n" + report);
        new AlertDialog.Builder(activity)
                .setTitle(LauncherLanguage.text("资源缺失或损坏 · 游戏未启动", "Resources missing or damaged · game not started"))
                .setMessage(message)
                .setPositiveButton(LauncherLanguage.text("导入旧版 APK…", "Import old APK…"), (dialog, which) -> {
                    if (activity instanceof LauncherActivity) ((LauncherActivity) activity).beginOldApkImport();
                })
                .setNeutralButton(LauncherLanguage.text("安装 DATA / FULL", "Install DATA / FULL"), (dialog, which) -> openReleases(activity))
                .setNegativeButton(LauncherLanguage.text("关闭", "Close"), null)
                .show();
    }

    static String localizedImportResult(ResourceImportCore.Result result) {
        StringBuilder zh = new StringBuilder();
        StringBuilder en = new StringBuilder();
        if (result.gameImported) {
            zh.append("已从所选旧版 APK 校验并导入原版游戏数据（IPA）。\n");
            en.append("Verified and imported the original game data (IPA) from the selected old APK.\n");
        } else if (result.gameReused) {
            zh.append("原版游戏数据已存在且校验通过，未重复写入。\n");
            en.append("Original game data already exists and passed verification; nothing was rewritten.\n");
        }
        if (result.texturesImported) {
            zh.append("已校验并导入 4× 高清纹理（34 张 PNG 与 PACK.json），已纳入持久资源目录，清除渲染缓存不会删除它。\n");
            en.append("Verified and imported the 4x texture pack (34 PNGs and PACK.json) into the protected resource store; clearing render caches will not remove it.\n");
        } else if (result.texturesReused) {
            zh.append("4× 高清纹理已存在且全部通过清单校验，未重复写入。\n");
            en.append("The 4x texture pack already exists and passed the full manifest check; nothing was rewritten.\n");
        }
        if (!result.gameFound) {
            zh.append("所选 APK 不含游戏本体（可能是仅壳更新包）。\n");
            en.append("The selected APK does not contain the game itself (it may be a shell-only update).\n");
        }
        if (!result.texturesFound) {
            zh.append("所选 APK 不含 4× 高清纹理；DATA 旧包只包含游戏本体。\n");
            en.append("The selected APK has no 4x HD textures; an old DATA package only contains the game.\n");
        }
        if (result.gameError != null) {
            zh.append("原版游戏数据未导入：").append(result.gameError).append('\n');
            en.append("Original game data was not imported: ").append(result.gameError).append('\n');
        }
        if (result.texturesError != null) {
            zh.append("4× 纹理未导入或未替换：").append(result.texturesError).append('\n');
            en.append("4x textures were not imported/replaced: ").append(result.texturesError).append('\n');
        }
        return LauncherLanguage.english() ? en.toString() : zh.toString();
    }

    static ResourceImportCore.Result importApkFromUri(Context context, Uri uri) throws IOException {
        if (uri == null || !"content".equals(uri.getScheme())) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "A user-selected content URI from the system document picker is required");
        }
        final Context app = context.getApplicationContext();
        ResourceContract contract = contract(app);
        ResourceStoreCore store = store(app);
        File root = store.rootDirectory();
        if (!root.isDirectory() && !root.mkdirs() && !root.isDirectory()) {
            throw new ResourceException(ResourceException.Kind.SPACE, "Could not create the managed resource directory");
        }
        File importDirectory = new File(root, "import");
        if (!importDirectory.isDirectory() && !importDirectory.mkdirs() && !importDirectory.isDirectory()) {
            throw new ResourceException(ResourceException.Kind.SPACE, "Could not create the import staging directory");
        }
        if (!importDirectory.getCanonicalFile().equals(importDirectory.getAbsoluteFile())) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE, "Linked import staging directory");
        }
        File[] stale = importDirectory.listFiles();
        if (stale != null) for (File old : stale) {
            if (old.isFile() && old.getName().matches("[.]pending-[0-9a-f-]{36}[.]apk")) old.delete();
        }
        long availableBefore = importDirectory.getUsableSpace();
        long declaredSize = declaredContentSize(app, uri);
        if (declaredSize > ResourceImportCore.MAX_APK_BYTES) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "Selected old APK exceeds the 1.5 GB import limit");
        }
        if (declaredSize > 0 && availableBefore > 0
                && !ResourceImportCore.planSpace(availableBefore, declaredSize, 0).enough()) {
            throw new ResourceException(ResourceException.Kind.SPACE,
                    "Not enough free space to stage the selected APK safely: "
                            + ResourceImportCore.planSpace(availableBefore, declaredSize, 0).describe());
        }
        final File staging = new File(importDirectory, ".pending-" + UUID.randomUUID() + ".apk");
        try {
            long total = 0;
            long nextSpaceCheck = 16L * 1024 * 1024;
            byte[] buffer = new byte[1024 * 1024];
            InputStream input;
            try {
                input = app.getContentResolver().openInputStream(uri);
            } catch (SecurityException error) {
                throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                        "The document provider no longer grants access to the selected file", error);
            }
            if (input == null) {
                throw new ResourceException(ResourceException.Kind.INVALID_SOURCE, "The selected file could not be opened");
            }
            try (InputStream in = input; FileOutputStream out = new FileOutputStream(staging)) {
                int count;
                while ((count = in.read(buffer)) != -1) {
                    ResourceDigest.checkpoint();
                    total += count;
                    if (total > ResourceImportCore.MAX_APK_BYTES) {
                        throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                                "Selected old APK exceeds the 1.5 GB import limit");
                    }
                    if (total >= nextSpaceCheck) {
                        long freeNow = staging.getParentFile().getUsableSpace();
                        if (freeNow > 0 && freeNow < ResourceImportCore.IMPORT_RESERVE_BYTES) {
                            throw new ResourceException(ResourceException.Kind.SPACE,
                                    "Free space fell below the 64 MiB staging reserve while copying the APK");
                        }
                        nextSpaceCheck = total + 16L * 1024 * 1024;
                    }
                    out.write(buffer, 0, count);
                }
                out.getFD().sync();
            } catch (SecurityException error) {
                throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                        "Access to the selected file was revoked while reading; choose it again", error);
            } catch (ResourceException error) {
                throw error;
            } catch (IOException error) {
                long freeNow = importDirectory.getUsableSpace();
                if (freeNow > 0 && freeNow < ResourceImportCore.IMPORT_RESERVE_BYTES) {
                    throw new ResourceException(ResourceException.Kind.SPACE,
                            "The staging copy ran out of space: " + error.getMessage(), error);
                }
                throw error;
            }
            if (total < 1024) {
                throw new ResourceException(ResourceException.Kind.INVALID_SOURCE, "Selected file is too small to be an APK");
            }
            // Now that the actual archive is staged, inspect member names to
            // reserve only the canonical outputs that are still missing.
            boolean gameNeeded = !store.inspectPublishedGame(contract).valid();
            boolean texturesNeeded = !store.inspectPublishedTextures(contract).valid();
            long extractionBytes = 0;
            try {
                extractionBytes = ResourceImportCore.estimateExtractionBytes(contract, staging, gameNeeded, texturesNeeded);
            } catch (IOException unreadable) {
                // The import itself reports the archive/signature error below.
            }
            if (extractionBytes > 0) {
                long available = availableBefore > 0 ? availableBefore : importDirectory.getUsableSpace();
                ResourceImportCore.SpaceBudget budget = ResourceImportCore.planSpace(available, total, extractionBytes);
                Log.i(TAG, "[DSresources] old APK space budget variant=" + BuildConfig.PACKAGE_VARIANT
                        + " gameNeeded=" + gameNeeded + " texturesNeeded=" + texturesNeeded + " " + budget.describe());
                if (!budget.enough()) {
                    throw new ResourceException(ResourceException.Kind.SPACE,
                            "Not enough free space for verified extraction: " + budget.describe());
                }
            }
            ResourceImportCore.Result result = ResourceImportCore.importApk(store, contract, staging,
                    archive -> validateOldApkSignature(app, contract, archive));
            Log.i(TAG, "[DSresources] imported old APK variant=" + BuildConfig.PACKAGE_VARIANT
                    + " bytes=" + total + " " + result.describe());
            return result;
        } catch (InterruptedIOException interrupted) {
            throw new ResourceException(ResourceException.Kind.CANCELLED, "Import interrupted", interrupted);
        } finally {
            if (staging.exists()) staging.delete();
        }
    }

    @SuppressWarnings("deprecation")
    private static void validateOldApkSignature(Context context, ResourceContract contract, File archive) throws IOException {
        PackageManager manager = context.getPackageManager();
        PackageInfo info = manager.getPackageArchiveInfo(archive.getAbsolutePath(), PackageManager.GET_SIGNATURES);
        if (info == null || info.packageName == null || info.signatures == null || info.signatures.length == 0) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "Selected file is not a signed Android APK");
        }
        if (!info.packageName.equals(HOST_PACKAGE) && !info.packageName.startsWith(HOST_PACKAGE + ".")) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "Selected APK belongs to another application: " + info.packageName);
        }
        Set<String> archiveSigners = signerHashes(info.signatures);
        PackageInfo own;
        try {
            own = manager.getPackageInfo(context.getPackageName(), PackageManager.GET_SIGNATURES);
        } catch (PackageManager.NameNotFoundException error) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "Installed package signing identity is unavailable", error);
        }
        Set<String> ownSigners = own.signatures == null ? new HashSet<String>() : signerHashes(own.signatures);
        if (archiveSigners.isEmpty() || ownSigners.isEmpty() || !ownSigners.containsAll(archiveSigners)) {
            throw new ResourceException(ResourceException.Kind.INVALID_SOURCE,
                    "Selected APK signing certificate differs from this installation");
        }
        Log.i(TAG, "[DSresources] old APK signer verified package=" + info.packageName
                + " versionCode=" + info.versionCode + " signers=" + archiveSigners.size());
    }

    private static Set<String> signerHashes(Signature[] signatures) throws IOException {
        Set<String> result = new HashSet<>();
        for (Signature signature : signatures) {
            result.add(ResourceDigest.hex(ResourceDigest.sha256().digest(signature.toByteArray())));
        }
        return result;
    }

    private static String readSmallText(InputStream input, int limit) throws IOException {
        return new String(ResourceContract.readBounded(input, limit), "UTF-8");
    }

    private static long declaredContentSize(Context context, Uri uri) {
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.SIZE}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE);
                if (column >= 0 && !cursor.isNull(column)) return cursor.getLong(column);
            }
        } catch (Exception ignored) {
            // Providers may not expose metadata; fall back to the asset length.
        }
        try (android.content.res.AssetFileDescriptor descriptor =
                     context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (descriptor != null && descriptor.getLength() > 0) return descriptor.getLength();
        } catch (Exception ignored) {
            // Unknown length: the copy loop still enforces the reserve dynamically.
        }
        return -1;
    }
}
