// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.lab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itoolverse.sabsorted.R

private const val PAGE_SIZE = 50

/** One page of the log, newest first. [page] counts from 0. */
class LogPage(
    val rows: List<LabRecord>,
    val page: Int,
    val pageCount: Int,
)

/** [records] are oldest first. A page past the end gives the last one. */
fun logPage(
    records: List<LabRecord>,
    page: Int,
    size: Int = PAGE_SIZE,
): LogPage {
    val count = ((records.size + size - 1) / size).coerceAtLeast(1)
    val shown = page.coerceIn(0, count - 1)
    return LogPage(records.asReversed().drop(shown * size).take(size), shown, count)
}

@Composable
fun LabLogScreen(
    log: LogPage,
    modifier: Modifier = Modifier,
    onPage: (Int) -> Unit = {},
    onBack: () -> Unit = {},
) {
    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Header(onBack)
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().testTag("lab_log_events_list")) {
                if (log.rows.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.lab_log_empty),
                            modifier = Modifier.testTag("lab_log_empty_text"),
                        )
                    }
                }
                items(log.rows) { Event(it) }
            }
            Pager(log, onPage)
        }
    }
}

@Composable
private fun Header(onBack: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onBack, modifier = Modifier.testTag("lab_log_back_button")) {
            Text(stringResource(R.string.lab_log_back))
        }
        Text(
            text = stringResource(R.string.lab_log_title),
            modifier = Modifier.testTag("lab_log_title_text"),
            style = MaterialTheme.typography.titleLarge,
        )
    }
}

@Composable
private fun Event(record: LabRecord) {
    Text(
        text =
            stringResource(
                R.string.lab_log_row,
                labTime(record.wallMillis),
                record.area.name,
                record.step.name,
                record.id,
                record.value,
                record.pid,
            ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("lab_log_event_text"),
        style = MaterialTheme.typography.bodyMedium,
    )
    HorizontalDivider()
}

@Composable
private fun Pager(
    log: LogPage,
    onPage: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = { onPage(log.page - 1) },
            modifier = Modifier.testTag("lab_log_newer_button"),
            enabled = log.page > 0,
        ) {
            Text(stringResource(R.string.lab_log_newer))
        }
        Text(
            text = stringResource(R.string.lab_log_page, log.page + 1, log.pageCount),
            modifier = Modifier.testTag("lab_log_page_text"),
        )
        OutlinedButton(
            onClick = { onPage(log.page + 1) },
            modifier = Modifier.testTag("lab_log_older_button"),
            enabled = log.page < log.pageCount - 1,
        ) {
            Text(stringResource(R.string.lab_log_older))
        }
    }
}
