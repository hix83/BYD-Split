package ru.logunov.bydsplit;

import android.app.*;
import java.util.*;

/** These manual tools close with their activity, including confirmations and native helpers. */
final class DialogScope {
    private static final Map<Activity,Set<Dialog>> dialogs=new WeakHashMap<>();
    static void add(Activity activity,Dialog dialog){dialogs.computeIfAbsent(activity,a->new LinkedHashSet<>()).add(dialog);}
    static void remove(Activity activity,Dialog dialog){Set<Dialog> set=dialogs.get(activity);if(set!=null){set.remove(dialog);if(set.isEmpty())dialogs.remove(activity);}}
    static void close(Activity activity){Set<Dialog> set=dialogs.remove(activity);if(set!=null)for(Dialog dialog:new ArrayList<>(set))if(dialog.isShowing())dialog.dismiss();}
}
