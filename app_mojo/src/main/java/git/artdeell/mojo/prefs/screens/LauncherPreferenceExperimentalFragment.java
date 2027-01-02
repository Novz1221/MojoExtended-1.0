package git.artdeell.mojo.prefs.screens;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AlertDialog;

import androidx.preference.SwitchPreferenceCompat;

import git.artdeell.mojo.utils.GpuUtils;

import git.artdeell.mojo.R;
import git.artdeell.mojo.BuildConfig;
import git.artdeell.mojo.Tools;
import git.artdeell.mojo.contracts.OpenDocumentWithExtension;
import git.artdeell.mojo.prefs.LauncherPreferences;
import git.artdeell.mojo.vulkan.DriverInstaller;
import git.artdeell.mojo.vulkan.DriverManager;
import git.artdeell.mojo.vulkan.PowerVrDriver;
import git.artdeell.mojo.vulkan.driver.Driver;
import git.artdeell.mojo.vulkan.ui.DriverConfigDialog;

public class LauncherPreferenceExperimentalFragment extends LauncherPreferenceFragment {
    private AlertDialog downloadDialog;
    private boolean downloading;
    private final ActivityResultLauncher<Object> installDriver = registerForActivityResult(
            new OpenDocumentWithExtension("zip"), uri -> {
                if (uri != null && getContext() != null) {
                    DriverInstaller.installDriverFromUri(requireContext(), uri, () -> {
                        if (isAdded() && getView() != null) openInstalledDrivers();
                    });
                }
            });

    @Override
    public void onCreatePreferences(Bundle b, String str) {
        addPreferencesFromResource(R.xml.pref_experimental);
        SwitchPreferenceCompat sysmem = requirePreference("freedrenoSysmem", SwitchPreferenceCompat.class);
        SwitchPreferenceCompat ubwc = requirePreference("ubwcWorkaround", SwitchPreferenceCompat.class);
        boolean hasFreedreno = GpuUtils.getGlInfo().isAdreno();
        sysmem.setVisible(hasFreedreno);
        ubwc.setVisible(hasFreedreno);
        SwitchPreferenceCompat system = requirePreference("zinkPreferSystemDriver", SwitchPreferenceCompat.class);
        system.setChecked(LauncherPreferences.PREF_ZINK_PREFER_SYSTEM_DRIVER);
        system.setVisible(DriverManager.isSupportedByDevice()
                && (!BuildConfig.BUILD_TYPE.equals("gplay") || hasFreedreno));
        requirePreference("manageDrivers").setVisible(DriverManager.isSupportedByDevice()
                && !BuildConfig.BUILD_TYPE.equals("gplay"));
        requirePreference("manageDrivers").setOnPreferenceClickListener(pref -> {
            openDriverChoices();
            return true;
        });
        updateDriverSummary();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        super.onSharedPreferenceChanged(prefs, key);
        if ("customVulkanDriver".equals(key) || "zinkPreferSystemDriver".equals(key)) updateDriverSummary();
    }

    private void updateDriverSummary() {
        boolean system = LauncherPreferences.PREF_ZINK_PREFER_SYSTEM_DRIVER;
        requirePreference("zinkPreferSystemDriver", SwitchPreferenceCompat.class).setChecked(system);
        Driver driver = DriverManager.getPreferredDriver();
        requirePreference("manageDrivers").setSummary(system
                ? getString(R.string.preference_vulkan_driver_system_title)
                : PowerVrDriver.installed() != null && DriverManager.isPreferredDriver(PowerVrDriver.installed())
                    ? PowerVrDriver.TITLE : driver.getName());
    }

    private void openDriverChoices() {
        int selected = LauncherPreferences.PREF_ZINK_PREFER_SYSTEM_DRIVER ? 0
                : PowerVrDriver.installed() != null && DriverManager.isPreferredDriver(PowerVrDriver.installed()) ? 1 : -1;
        new AlertDialog.Builder(requireContext())
                .setTitle(R.string.driver_config_pref_title)
                .setSingleChoiceItems(new CharSequence[]{getString(R.string.preference_vulkan_driver_system_title),
                        PowerVrDriver.TITLE, getString(R.string.pvr_manage)}, selected, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) {
                        LauncherPreferences.DEFAULT_PREF.edit().putBoolean("zinkPreferSystemDriver", true).apply();
                        LauncherPreferences.loadPreferences(requireContext());
                        updateDriverSummary();
                    } else if (which == 1) {
                        showPowerVr();
                    } else {
                        openInstalledDrivers();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null).show();
    }

    private void openInstalledDrivers() {
        DriverConfigDialog dialog = new DriverConfigDialog();
        dialog.prepare(requireContext(), installDriver);
        dialog.onDismiss(() -> {
            if (isAdded() && getView() != null) {
                LauncherPreferences.loadPreferences(requireContext());
                updateDriverSummary();
            }
        });
        dialog.show();
    }

    private void showPowerVr() {
        boolean supported = PowerVrDriver.isSupported();
        AlertDialog dialog = new AlertDialog.Builder(requireContext())
                .setTitle(PowerVrDriver.TITLE)
                .setMessage(supported ? R.string.pvr_driver_info : R.string.pvr_unsupported)
                .setPositiveButton(PowerVrDriver.installed() == null ? R.string.pvr_download : R.string.driver_config_use,
                        (d, w) -> {
                            if (PowerVrDriver.installed() == null) downloadPowerVr();
                            else selectPowerVr(PowerVrDriver.installed());
                        })
                .setNegativeButton(android.R.string.cancel, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(supported && !downloading);
    }

    private void selectPowerVr(Driver driver) {
        DriverManager.setPreferredDriver(driver);
        LauncherPreferences.DEFAULT_PREF.edit().putBoolean("zinkPreferSystemDriver", false).apply();
        LauncherPreferences.loadPreferences(requireContext());
        updateDriverSummary();
        Toast.makeText(requireContext(), R.string.pvr_selected, Toast.LENGTH_LONG).show();
    }

    private void downloadPowerVr() {
        if (downloading) return;
        downloading = true;
        Activity activity = requireActivity();
        Context app = activity.getApplicationContext();
        ProgressBar progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        downloadDialog = new AlertDialog.Builder(activity).setTitle(PowerVrDriver.TITLE)
                .setView(progress).setCancelable(false).show();
        git.artdeell.mojo.MojoApplication.sExecutorService.execute(() -> {
            Driver driver = null;
            Exception failure = null;
            try {
                driver = PowerVrDriver.download(app, (current, max) -> activity.runOnUiThread(() -> {
                    if (downloadDialog == null) return;
                    if (max > 0) {
                        progress.setIndeterminate(false);
                        progress.setMax(max);
                        progress.setProgress(current);
                    }
                }));
            } catch (Exception e) {
                failure = e;
            }
            Driver installed = driver;
            Exception error = failure;
            Tools.runOnUiThread(() -> {
                downloading = false;
                if (downloadDialog != null) downloadDialog.dismiss();
                downloadDialog = null;
                // Keep the requested selection even if this settings screen was closed.
                if (error == null) {
                    DriverManager.setPreferredDriver(installed);
                    LauncherPreferences.DEFAULT_PREF.edit().putBoolean("zinkPreferSystemDriver", false).apply();
                    LauncherPreferences.loadPreferences(app);
                }
                if (!isAdded() || getView() == null || activity.isFinishing() || activity.isDestroyed()) return;
                if (error == null) {
                    updateDriverSummary();
                    Toast.makeText(activity, R.string.pvr_selected, Toast.LENGTH_LONG).show();
                }
                else new AlertDialog.Builder(activity).setTitle(R.string.download_failed)
                        .setMessage(error.toString()).setPositiveButton(android.R.string.ok, null).show();
            });
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        LauncherPreferences.loadPreferences(requireContext());
        updateDriverSummary();
    }

    @Override
    public void onDestroyView() {
        if (downloadDialog != null) downloadDialog.dismiss();
        downloadDialog = null;
        super.onDestroyView();
    }
}
