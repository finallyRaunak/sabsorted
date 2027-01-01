// The data layer of one process, as DataModule and SyncModule build it.

package com.itoolverse.sabsorted.messaging.sequence

import com.itoolverse.sabsorted.data.decisions.CatchUp
import com.itoolverse.sabsorted.data.decisions.DecisionLock
import com.itoolverse.sabsorted.data.decisions.DecisionWriter
import com.itoolverse.sabsorted.data.decisions.WriterLock
import com.itoolverse.sabsorted.data.fake.FakeImports
import com.itoolverse.sabsorted.data.repository.StoredDecisionRepository
import com.itoolverse.sabsorted.data.search.IndexCleaner
import com.itoolverse.sabsorted.data.store.ReceiveStore
import com.itoolverse.sabsorted.data.sync.Arrivals
import com.itoolverse.sabsorted.data.sync.ContactChanges
import com.itoolverse.sabsorted.data.sync.Countries
import com.itoolverse.sabsorted.data.sync.DataStartup
import com.itoolverse.sabsorted.data.sync.FirstImport
import com.itoolverse.sabsorted.data.sync.LightPass
import com.itoolverse.sabsorted.data.sync.MessageSorting
import com.itoolverse.sabsorted.data.sync.MessageSync
import com.itoolverse.sabsorted.data.sync.MessageWriter
import com.itoolverse.sabsorted.data.sync.OwnNumberChange
import com.itoolverse.sabsorted.data.sync.Rebuild
import com.itoolverse.sabsorted.data.sync.SenderFactsReader
import com.itoolverse.sabsorted.data.sync.SortedRows
import com.itoolverse.sabsorted.di.KnownNumbers
import com.itoolverse.sabsorted.messaging.alert.SnapshotDecisionHook
import com.itoolverse.sabsorted.messaging.alert.SnapshotKeeper
import com.itoolverse.sabsorted.messaging.receive.AlertFloor
import com.itoolverse.sabsorted.messaging.receive.syncCodeRing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Suppress("LongParameterList") // Each is a part of the app it is joined to.
internal class DataParts(
    phone: Phone,
    val databases: GatedDatabases,
    val store: StoreMessages,
    app: CoroutineScope,
    keeper: () -> SnapshotKeeper,
    floor: () -> AlertFloor,
    received: () -> ReceiveStore,
    after: SortedRows,
) {
    val numbers = KnownNumbers(phone.phoneState)
    val writerLock = WriterLock()
    val countries = Countries(phone.phoneState, phone.facts)
    val catchUp = CatchUp(databases, writerLock, phone.facts, phone.facts)
    val decisionLock = DecisionLock()
    val decisionWriter =
        DecisionWriter(databases, store, countries, phone.facts, numbers::now, phone.facts, decisionLock)
    private val sorting =
        MessageSorting(
            SenderFactsReader(phone.facts, store, phone.facts, numbers::now),
            countries,
            numbers::now,
            phone.facts,
        )
    val writer =
        MessageWriter(
            databases = databases,
            store = store,
            access = phone.facts,
            lock = writerLock,
            catchUp = catchUp,
            decisionWriter = decisionWriter,
            sorting = sorting,
            countries = countries,
            formatter = phone.facts,
            ownNumbers = numbers::now,
            clock = phone.facts,
            sortedRows = after,
            codeRing = syncCodeRing(floor, received, phone.phoneState, PACKAGE),
        )
    val firstImport = FirstImport(store, databases, writer, phone.facts)
    val rebuild = Rebuild(store, databases, writer)
    val decisions =
        StoredDecisionRepository(databases, decisionWriter, catchUp, SnapshotDecisionHook(keeper)) {
            app.launch { rebuild.run() }
        }
    private val contacts = ContactChanges(phone.facts, databases, writerLock, phone.facts, numbers::now)
    private val arrivals = Arrivals(store, writer, databases, writerLock, contacts, phone.facts)
    val pass =
        LightPass(
            store,
            databases,
            writer,
            arrivals,
            writerLock,
            catchUp,
            phone.facts,
            numbers::now,
            phone.facts,
        )
    val sync = MessageSync(pass, contacts, arrivals, store, rebuild)
    val cleaner = IndexCleaner(databases)
    val imports = FakeImports()
    val startup =
        DataStartup(
            databases = databases,
            access = phone.facts,
            lock = writerLock,
            ownNumbers =
                OwnNumberChange(
                    source = { mapOf(1 to OWN) },
                    settings = phone.phoneState,
                    store = store,
                    databases = databases,
                    lock = writerLock,
                    countries = countries,
                    formatter = phone.facts,
                    onRenamed = { app.launch { keeper().refresh() } },
                ),
            catchUp = catchUp,
            sync = sync,
            contacts = contacts,
            imports = imports,
            rebuild = rebuild,
            cleaner = cleaner,
        )
}
