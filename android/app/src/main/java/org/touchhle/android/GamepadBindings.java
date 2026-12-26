/* This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/. */

package org.touchhle.android;

import java.util.Locale;

/** The action IDs and button tokens are shared with the PC binding file. */
final class GamepadBindings {
    static final String KEY = "gamepad_bindings";
    static final String[] ACTIONS = {
            "interact", "kinesis", "reload", "stasis", "melee", "primary", "cursor", "pause", "locator", "quick_turn"
    };
    static final String[] BUTTONS = {
            "A", "B", "X", "Y", "LB", "RB", "START", "BACK", "LS", "RS"
    };

    static final String STICKS = "gamepad_sticks_v2";
    static final String VIBRATION = "gamepad_vibration";
    static final String MANUAL_SPRINT = "gamepad_manual_sprint";
    // Keep these seven integer ranges in sync with ds_android_gamepad::Settings.
    static int[] options(String text,int[] mapping) {
        // An old custom fire key stays a primary fire key until explicitly changed.
        int[] preset={0, mapping[5]==5 ? 1 : 0, 100,14,0,0,10};
        if(text==null) return preset;
        String[] tokens=text.split(",",-1);
        if(tokens.length!=preset.length) return preset;
        int[] limits={1,1,500,50,1,1,50};
        for(int i=0;i<limits.length;i++){
            try{
                int v=Integer.parseInt(tokens[i]);
                if(v>=0 && v<=limits[i] && (i!=2 || (v>=5 && v%5==0))) preset[i]=v;
            }catch(NumberFormatException ignored){}
        }
        return preset;
    }
    static String encode(int[] values){
        StringBuilder s=new StringBuilder();
        for(int value:values){if(s.length()>0)s.append(',');s.append(value);}
        return s.toString();
    }

    private GamepadBindings() { }

    static int[] defaults() {
        int[] mapping = new int[ACTIONS.length];
        for (int i = 0; i < mapping.length; i++) mapping[i] = i;
        // Android has no cursor mode. START is the pause/resume control.
        mapping[6]=7; // deprecated cursor slot, kept only for file compatibility
        mapping[7]=6;
        mapping[8]=9;
        mapping[9]=8;
        return mapping;
    }

    static int[] parse(String text) {
        int[] mapping = defaults();
        if (text == null) return mapping;
        int actionsSeen = 0;
        for (String raw : text.split("\\r?\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int equals = line.indexOf('=');
            if (equals < 1) return defaults();
            int action = indexOf(ACTIONS, line.substring(0, equals).trim());
            int button = indexOf(BUTTONS, line.substring(equals + 1).trim().toUpperCase(Locale.ROOT));
            if (action < 0 || button < 0 || (actionsSeen & (1 << action)) != 0) return defaults();
            actionsSeen |= 1 << action;
            mapping[action] = button;
        }
        // A partial legacy file may assign START to another action while
        // omitting pause. Move the new default pause slot to BACK so the
        // existing duplicate validation remains deterministic.
        if ((actionsSeen & (1 << 7)) == 0) {
            boolean duplicate = false;
            for (int i = 0; i < mapping.length; i++) {
                if (i != 7 && (actionsSeen & (1 << i)) != 0 && mapping[i] == mapping[7]) {
                    duplicate = true;
                    break;
                }
            }
            boolean backFree = true;
            for (int i = 0; i < mapping.length; i++) {
                if (i != 7 && mapping[i] == 7) {
                    backFree = false;
                    break;
                }
            }
            if (duplicate && mapping[7] == 6 && backFree) mapping[7] = 7;
        }
        // Migrate only the exact old stock profile. Explicit custom bindings stay intact.
        int[] legacy = {0,1,2,3,4,5,6,7,9,8};
        boolean fullProfile = actionsSeen == (1 << mapping.length) - 1;
        boolean legacyStock = fullProfile;
        for (int i=0; i<mapping.length && legacyStock;i++) legacyStock &= mapping[i] == legacy[i];
        if (legacyStock) mapping = defaults();
        int buttonsSeen = 0;
        for(int i=0;i<mapping.length;i++) {
            if(i>=8 && (actionsSeen & (1<<i))==0 && (buttonsSeen & (1<<mapping[i]))!=0) {
                // An older eight-action profile may already own L3 or R3.
                for(int candidate=0;candidate<BUTTONS.length;candidate++) {
                    if((buttonsSeen & (1<<candidate))==0 && (i==9 || mapping[9]!=candidate)){
                        mapping[i]=candidate;
                        break;
                    }
                }
            }
            int button=mapping[i];
            if ((buttonsSeen & (1 << button)) != 0) return defaults();
            buttonsSeen |= 1 << button;
        }
        return mapping;
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) if (values[i].equals(value)) return i;
        return -1;
    }

    static String serialize(int[] mapping) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < ACTIONS.length; i++) {
            text.append(ACTIONS[i]).append('=').append(BUTTONS[mapping[i]]).append('\n');
        }
        return text.toString();
    }

    /** Reassigning an occupied button swaps its previous action in one step. */
    static void assign(int[] mapping, int action, int button) {
        for (int other = 0; other < mapping.length; other++) {
            if (other != action && mapping[other] == button) {
                mapping[other] = mapping[action];
                break;
            }
        }
        mapping[action] = button;
    }
}
