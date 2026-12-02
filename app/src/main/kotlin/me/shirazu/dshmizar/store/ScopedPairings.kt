package me.shirazu.dshmizar.store

import android.content.Context
import me.shirazu.mizar.kit.CredentialStore
import me.shirazu.mizar.kit.PairedHost
import me.shirazu.mizar.kit.ServerScope
import me.shirazu.mizar.kit.account.AccountStoring

/** Resolves the pairings that belong to the persisted server and account session. */
object ScopedPairings {
    suspend fun load(
        context: Context,
        credentials: CredentialStore = EncryptedCredentialStore(context),
        accounts: AccountStoring = EncryptedAccountStore(context),
        selection: me.shirazu.mizar.kit.ServerSelection = ActivityStore(context).serverSelection(),
    ): List<PairedHost> = ServerScope.currentHosts(
        hosts = credentials.loadAll(),
        selection = selection,
        accountId = accounts.load()?.profile?.id,
    )
}
