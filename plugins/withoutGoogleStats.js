// MediaPipe brings Google's usage-stats uploader along. Taking out the service that announces its backend leaves it
// nothing to send to. Without this, blocking INTERNET alone could crash the app when the uploader tries to connect.
const { withAndroidManifest, AndroidConfig } = require('expo/config-plugins');

const NAME = 'com.google.android.datatransport.runtime.backends.TransportBackendDiscovery';

module.exports = (config) =>
  withAndroidManifest(config, (c) => {
    AndroidConfig.Manifest.ensureToolsAvailable(c.modResults);
    const app = AndroidConfig.Manifest.getMainApplicationOrThrow(c.modResults);
    app.service = (app.service ?? []).filter((s) => s.$['android:name'] !== NAME);
    app.service.push({ $: { 'android:name': NAME, 'tools:node': 'remove' } });
    return c;
  });
