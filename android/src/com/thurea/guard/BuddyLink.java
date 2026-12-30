package com.thurea.guard;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Opens a scanned or tapped buddy invite. Any app can start this, so it only shows whose invite
 *  it is on the Buddy page: the person accepts it there. */
public class BuddyLink extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String link = getIntent().getDataString();
        // A child's phone has no buddies: it opens Thurea's home instead.
        if (link == null || link.length() > 8000 || "child".equals(Native.family(this).optString("role")))
            startActivity(new Intent(this, MainActivity.class));
        else PageActivity.openInvite(this, link);
        finish();
    }
}
