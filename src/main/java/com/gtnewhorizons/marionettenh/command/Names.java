package com.gtnewhorizons.marionettenh.command;

/** How close a mistyped command or argument name is to a real one. */
public final class Names {

    private Names() {}

    /** 0 when one name holds the other, else how many letters differ. */
    public static int score(String typed, String real) {
        if (real.contains(typed) || real.length() > 2 && typed.contains(real)) return 0;
        return distance(typed, real);
    }

    private static int distance(String a, String b) {
        int[] row = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) row[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int above = row[j];
                row[j] = Math
                    .min(Math.min(row[j] + 1, row[j - 1] + 1), diagonal + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diagonal = above;
            }
        }
        return row[b.length()];
    }
}
