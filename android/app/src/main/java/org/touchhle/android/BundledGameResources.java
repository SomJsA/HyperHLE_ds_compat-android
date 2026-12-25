package org.touchhle.android;

import android.content.Context;
import java.io.File;
import java.io.IOException;

/**
 * Shared launcher/native-Activity resource entry point. Both processes resolve
 * the same verified persistent store; UPDATEONLY can only reuse or import
 * resources, while FULL/DATA carry the canonical game (and FULL the 4x pack).
 */
final class BundledGameResources {
    private BundledGameResources() { }
    static File ipa(Context context) throws IOException {
        ResourceContract contract = ResourceRecovery.contract(context);
        return ResourceRecovery.ensureGame(context, contract, ResourceRecovery.store(context));
    }
    static File textures(Context context, boolean selected) throws IOException {
        if (!selected) return null;
        ResourceContract contract = ResourceRecovery.contract(context);
        return ResourceRecovery.ensureTextures(context, contract, ResourceRecovery.store(context));
    }
    static File texturesForGame(Context context) throws IOException {
        ResourceContract contract = ResourceRecovery.contract(context);
        return ResourceRecovery.ensureTexturesForRuntime(context, contract, ResourceRecovery.store(context));
    }
    static boolean hasPublishedTextures(Context context) {
        try {
            ResourceContract contract = ResourceRecovery.contract(context);
            return ResourceRecovery.store(context).hasPublishedTextures(contract);
        } catch (IOException error) {
            return false;
        }
    }
}
