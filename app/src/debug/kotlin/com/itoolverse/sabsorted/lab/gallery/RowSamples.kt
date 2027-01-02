package com.itoolverse.sabsorted.lab.gallery

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.itoolverse.sabsorted.R
import com.itoolverse.sabsorted.ui.components.AvatarLook
import com.itoolverse.sabsorted.ui.components.GroupCard
import com.itoolverse.sabsorted.ui.components.MessageRow
import com.itoolverse.sabsorted.ui.components.MessageRowLoading
import com.itoolverse.sabsorted.ui.components.Tag
import com.itoolverse.sabsorted.ui.components.TagKind
import com.itoolverse.sabsorted.ui.theme.Space

@Composable
internal fun RowSamples() =
    Panel {
        Captioned(R.string.lab_gallery_row_code) { GroupCard { CodeRow() } }
        Captioned(R.string.lab_gallery_row_person) { GroupCard { PersonRow() } }
        Captioned(R.string.lab_gallery_row_business) {
            GroupCard {
                BankRow()
                OrderRow()
            }
        }
        Captioned(R.string.lab_gallery_row_sim) { GroupCard { SimRow() } }
        Captioned(R.string.lab_gallery_row_muted) { GroupCard { MutedRow() } }
        Captioned(R.string.lab_gallery_row_risky) { GroupCard { RiskyRow() } }
        Captioned(R.string.lab_gallery_row_selected) { GroupCard { SelectedRow() } }
        Captioned(R.string.lab_gallery_row_loading) { GroupCard { MessageRowLoading() } }
    }

@Composable
private fun CodeRow() {
    val name = stringResource(R.string.lab_gallery_name_kartly)
    Sample(
        avatar = AvatarLook.Business(name),
        name = name,
        snippet = R.string.lab_gallery_text_kartly,
        time = R.string.lab_gallery_time_kartly,
        unread = true,
        below = { SampleCode(Modifier.padding(top = Space.s1)) },
    )
}

// The design draws the Hindi letter for this person.
@Composable
private fun PersonRow() =
    Sample(
        avatar = AvatarLook.Person(stringResource(R.string.lab_gallery_initial_maa)),
        name = stringResource(R.string.lab_gallery_name_maa),
        snippet = R.string.lab_gallery_text_maa,
        time = R.string.lab_gallery_time_maa,
        unread = true,
        pinned = true,
    )

@Composable
private fun BankRow() {
    val name = stringResource(R.string.lab_gallery_name_nila)
    Sample(
        avatar = AvatarLook.Business(name),
        name = name,
        snippet = R.string.lab_gallery_text_nila,
        time = R.string.lab_gallery_time_nila,
        unread = true,
        below = { Tag(TagKind.DEBIT, stringResource(R.string.lab_gallery_debit)) },
    )
}

@Composable
private fun OrderRow() {
    val name = stringResource(R.string.lab_gallery_name_vastra)
    Sample(
        avatar = AvatarLook.Business(name),
        name = name,
        snippet = R.string.lab_gallery_text_vastra,
        time = R.string.lab_gallery_time_vastra,
        below = { Tag(TagKind.DELIVERED, stringResource(R.string.lab_gallery_delivered)) },
    )
}

@Composable
private fun SimRow() {
    val name = stringResource(R.string.lab_gallery_name_papa)
    Sample(
        avatar = AvatarLook.Person(name),
        name = name,
        snippet = R.string.lab_gallery_text_papa,
        time = R.string.lab_gallery_time_papa,
        below = { Tag(TagKind.SIM, stringResource(R.string.lab_gallery_sim)) },
    )
}

@Composable
private fun MutedRow() {
    val name = stringResource(R.string.lab_gallery_name_chai)
    Sample(
        avatar = AvatarLook.Business(name),
        name = name,
        snippet = R.string.lab_gallery_text_chai,
        time = R.string.lab_gallery_time_chai,
        muted = true,
        below = { Tag(TagKind.OFFER, stringResource(R.string.lab_gallery_offer)) },
    )
}

@Composable
private fun RiskyRow() =
    Sample(
        avatar = AvatarLook.Warning,
        name = stringResource(R.string.lab_gallery_name_number),
        snippet = R.string.lab_gallery_text_number,
        time = R.string.lab_gallery_time_number,
        below = { Tag(TagKind.WARNING, stringResource(R.string.lab_gallery_suspicious)) },
    )

@Composable
private fun SelectedRow() {
    val name = stringResource(R.string.lab_gallery_name_dakiya)
    Sample(
        avatar = AvatarLook.Business(name),
        name = name,
        snippet = R.string.lab_gallery_text_dakiya,
        time = R.string.lab_gallery_time_dakiya,
        selected = true,
        below = { Tag(TagKind.DELIVERY, stringResource(R.string.lab_gallery_today_by)) },
    )
}

@Composable
private fun Sample(
    avatar: AvatarLook,
    name: String,
    @StringRes snippet: Int,
    @StringRes time: Int,
    unread: Boolean = false,
    pinned: Boolean = false,
    muted: Boolean = false,
    selected: Boolean = false,
    below: (@Composable () -> Unit)? = null,
) = MessageRow(
    avatar = avatar,
    name = name,
    snippet = stringResource(snippet),
    time = stringResource(time),
    onClick = {},
    onLongClick = {},
    unread = unread,
    pinned = pinned,
    muted = muted,
    selected = selected,
    below = below,
)
