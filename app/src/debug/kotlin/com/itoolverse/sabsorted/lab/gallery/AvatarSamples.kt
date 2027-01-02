package com.itoolverse.sabsorted.lab.gallery

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.brand.BrandLogo
import com.itoolverse.sabsorted.ui.components.Avatar
import com.itoolverse.sabsorted.ui.components.AvatarLook

// These names give the five colours in the order the design draws them.
private val BUSINESSES =
    listOf(
        R.string.lab_gallery_avatar_n,
        R.string.lab_gallery_avatar_k,
        R.string.lab_gallery_avatar_v,
        R.string.lab_gallery_avatar_s,
        R.string.lab_gallery_avatar_t,
    )

/** The last one has a made-up logo, which only a debug build holds, to show where a real one goes. */
@Composable
internal fun AvatarSamples() =
    Panel {
        Wrapped {
            Avatar(AvatarLook.Person(stringResource(R.string.lab_gallery_avatar_person)))
            BUSINESSES.forEach { Avatar(AvatarLook.Business(stringResource(it))) }
            Avatar(AvatarLook.Person(""))
            Avatar(AvatarLook.Warning)
            Avatar(
                AvatarLook.Business(
                    stringResource(R.string.lab_gallery_name_kartly),
                    BrandLogo(R.drawable.lab_gallery_logo),
                ),
            )
        }
    }
