package app.zerohome.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.HashSet;
import java.util.Set;

final class VpnControl {
    static final String PACKAGE = "com.fourksoft.openvpn";
    private static final long TIMEOUT_MS = 20_000;

    private final Activity activity;
    private final Runnable updated;
    private final ConnectivityManager connectivity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Set<Network> vpnNetworks = new HashSet<>();
    private Boolean target;
    private boolean observedNetwork;

    private final Runnable timeout = () -> {
        if (target != null) {
            if (target != connected()) {
                show(target ? R.string.vpn_connect_failed : R.string.vpn_disconnect_failed);
            }
            target = null;
            updated();
        }
    };

    private final ConnectivityManager.NetworkCallback networks = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network network) {
            vpnNetworks.add(network);
            connectionChanged();
        }

        @Override public void onLost(Network network) {
            vpnNetworks.remove(network);
            connectionChanged();
        }
    };

    VpnControl(Activity activity, Runnable updated) {
        this.activity = activity;
        this.updated = updated;
        connectivity = activity.getSystemService(ConnectivityManager.class);
        NetworkRequest request = new NetworkRequest.Builder()
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .build();
        connectivity.registerNetworkCallback(request, networks, handler);
    }

    boolean connected() {
        if (observedNetwork) {
            return !vpnNetworks.isEmpty();
        }
        Network network = connectivity.getActiveNetwork();
        NetworkCapabilities active = network == null ? null : connectivity.getNetworkCapabilities(network);
        return active != null && active.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }

    boolean pending() {
        return target != null;
    }

    boolean plannedConnection() {
        return target == null ? connected() : target;
    }

    boolean request(boolean connect) {
        Intent shortcut = new Intent(Intent.ACTION_VIEW,
                Uri.parse(connect ? "hidemyname://connect" : "hidemyname://disconnect"))
                .setPackage(PACKAGE)
                .addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            target = connect;
            activity.startActivity(shortcut);
            handler.removeCallbacks(timeout);
            handler.postDelayed(timeout, TIMEOUT_MS);
            if (connected() == connect) {
                finishRequest();
            }
            updated();
            return true;
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            finishRequest();
            updated();
            show(R.string.vpn_client_unavailable);
            return false;
        }
    }

    private void connectionChanged() {
        observedNetwork = true;
        if (target != null && connected() == target) {
            finishRequest();
        }
        updated();
    }

    private void finishRequest() {
        target = null;
        handler.removeCallbacks(timeout);
    }

    private void updated() {
        updated.run();
    }

    private void show(int message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }

    void close() {
        handler.removeCallbacksAndMessages(null);
        connectivity.unregisterNetworkCallback(networks);
    }
}
