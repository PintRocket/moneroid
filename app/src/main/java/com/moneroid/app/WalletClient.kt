package com.moneroid.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.moneroid.app.node.AppRpcTransport
import com.moneroid.core.net.NetworkGateway
import com.moneroid.wallet.ipc.IWalletService
import com.moneroid.wallet.service.WalletService

/**
 * Binds to the isolated wallet process, checks the protocol version, and checks that its
 * sandbox holds before giving it anything.
 */
class WalletClient(private val context: Context, private val gateway: NetworkGateway) {
    sealed interface Status {
        data object Disconnected : Status
        data class Connected(val protocolVersion: Int) : Status
        data class Incompatible(val remote: Int) : Status

        /** Native code in the wallet process could open a socket or read app files. Fail closed. */
        data class SandboxBroken(val leaks: Int) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Disconnected)
    val status: StateFlow<Status> = _status.asStateFlow()

    private var bound = false

    /** The bound, checked service; null unless [status] is Connected. */
    @Volatile var service: IWalletService? = null
        private set

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            try {
                attach(binder)
            } catch (_: RemoteException) {
                // The process died meanwhile: onServiceDisconnected follows and Android starts it again.
                service = null
                _status.value = Status.Disconnected
            }
        }

        private fun attach(binder: IBinder) {
            val svc = IWalletService.Stub.asInterface(binder)
            val v = svc.protocolVersion()
            if (v != IWalletService.PROTOCOL_VERSION) {
                _status.value = Status.Incompatible(v)
                unbind()
                return
            }
            // Runtime check on every connection: native code in the wallet process must not
            // be able to open sockets or read our files. If it can, the process gets no
            // transport and no wallet data.
            val leaks = svc.isolationProbe(context.filesDir.path)
            if (leaks != 0) {
                _status.value = Status.SandboxBroken(leaks)
                unbind()
                return
            }
            svc.attachTransport(AppRpcTransport(gateway))
            service = svc
            _status.value = Status.Connected(v)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            // The wallet process died: any open wallet is gone with it (nothing unsaved
            // is recoverable). WalletSession sees this and returns to the lock screen.
            service = null
            _status.value = Status.Disconnected
        }
    }

    fun bind() {
        if (bound) return
        bound = context.bindService(
            Intent(context, WalletService::class.java),
            connection,
            Context.BIND_AUTO_CREATE,
        )
    }

    fun unbind() {
        if (!bound) return
        context.unbindService(connection)
        bound = false
        service = null
        _status.value = Status.Disconnected
    }
}
