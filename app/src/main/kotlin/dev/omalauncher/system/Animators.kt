package dev.omalauncher.system

import android.content.ContentResolver
import android.provider.Settings

internal fun animatorsOff(resolver: ContentResolver) = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
