package git.artdeell.mojo.fragments;

import static git.artdeell.mojo.Tools.openPath;
import static git.artdeell.mojo.Tools.shareLog;

import android.content.Context;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.view.LayoutInflater;
import android.widget.ImageView;
import android.widget.TextView;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.kdt.mcgui.ProgressLayout;
import com.kdt.mcgui.mcVersionSpinner;

import git.artdeell.mojo.CustomControlsActivity;
import git.artdeell.mojo.authenticator.accounts.Account;
import git.artdeell.mojo.authenticator.accounts.Accounts;
import git.artdeell.mojo.authenticator.accounts.SkinPreview;
import git.artdeell.mojo.authenticator.accounts.Wardrobe;
import git.artdeell.mojo.utils.M3Dialog;
import java.io.IOException;
import java.io.InputStream;
import androidx.activity.result.contract.ActivityResultContracts;
import git.artdeell.mojo.R;

import git.artdeell.mojo.Tools;
import git.artdeell.mojo.contracts.OpenDocumentWithExtension;
import git.artdeell.mojo.extra.ExtraConstants;
import git.artdeell.mojo.extra.ExtraCore;
import git.artdeell.mojo.instances.Instance;
import git.artdeell.mojo.instances.Instances;
import git.artdeell.mojo.utils.FileUtils;

import java.io.File;

public class MainMenuFragment extends Fragment {
    public static final String TAG = "MainMenuFragment";

    private mcVersionSpinner mVersionSpinner;

    private final ActivityResultLauncher<Object> mModInstallerLauncher =
            registerForActivityResult(new OpenDocumentWithExtension("jar"), (data)->{
                if(data != null) Tools.launchModInstaller(requireContext(), data);
            });

    // ---- Skin kustom (Wardrobe v2) ----
    private Bitmap mSkinPending;
    private ImageView mSkinPreview;
    private final ActivityResultLauncher<String> mSkinPicker =
            registerForActivityResult(new ActivityResultContracts.GetContent(), this::onSkinPicked);

    private void showSkinDialog() {
        Context context = requireContext();
        Account account = Accounts.getCurrent();
        if (account == null) {
            Toast.makeText(context, R.string.m3_skin_no_account, Toast.LENGTH_SHORT).show();
            return;
        }
        mSkinPending = null;
        View content = LayoutInflater.from(context).inflate(R.layout.dialog_m3_wardrobe, null);
        mSkinPreview = content.findViewById(R.id.wd_preview);
        mSkinPreview.setImageBitmap(Wardrobe.body(context, account));
        TextView confirm = content.findViewById(R.id.wd_confirm);
        confirm.setAlpha(0.5f);
        Dialog dialog = M3Dialog.show(context, content, 0.62f);
        content.findViewById(R.id.wd_change).setOnClickListener(v -> mSkinPicker.launch("image/*"));
        content.findViewById(R.id.wd_cancel).setOnClickListener(v -> dialog.dismiss());
        confirm.setOnClickListener(v -> {
            if (mSkinPending == null) return;
            try {
                Wardrobe.saveSkin(context, account, mSkinPending);
                Toast.makeText(context, R.string.m3_skin_saved, Toast.LENGTH_SHORT).show();
                dialog.dismiss();
                ExtraCore.setValue(ExtraConstants.REFRESH_ACCOUNT_SPINNER, true);
            } catch (IOException e) {
                Tools.showError(context, e);
            }
        });
        dialog.setOnDismissListener(d -> mSkinPreview = null);
    }

    private void onSkinPicked(@Nullable Uri uri) {
        if (uri == null || mSkinPreview == null) return;
        Context context = requireContext();
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            Bitmap bitmap = in == null ? null : BitmapFactory.decodeStream(in);
            boolean validShape = bitmap != null && bitmap.getWidth() >= 64
                    && (bitmap.getWidth() == bitmap.getHeight() || bitmap.getWidth() == bitmap.getHeight() * 2);
            if (!validShape) {
                Toast.makeText(context, R.string.m3_skin_invalid, Toast.LENGTH_LONG).show();
                return;
            }
            mSkinPending = bitmap;
            mSkinPreview.setImageBitmap(SkinPreview.body(bitmap, 20));
            View confirm = mSkinPreview.getRootView().findViewById(R.id.wd_confirm);
            if (confirm != null) confirm.setAlpha(1f);
        } catch (IOException e) {
            Tools.showError(context, e);
        }
    }

    public MainMenuFragment(){
        super(R.layout.fragment_launcher);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        Button mNewsButton = view.findViewById(R.id.news_button);
        Button mDownloadButton = view.findViewById(R.id.download_button);
        Button mCustomControlButton = view.findViewById(R.id.custom_control_button);
        Button mInstallJarButton = view.findViewById(R.id.install_jar_button);
        Button mShareLogsButton = view.findViewById(R.id.share_logs_button);
        Button mOpenDirectoryButton = view.findViewById(R.id.open_files_button);

        ImageButton mEditProfileButton = view.findViewById(R.id.edit_profile_button);
        Button mPlayButton = view.findViewById(R.id.play_button);
        mVersionSpinner = view.findViewById(R.id.mc_version_spinner);

        mNewsButton.setOnClickListener(v -> Tools.swapFragment(requireActivity(), FileManagerFragment.class, FileManagerFragment.TAG, null));
        mDownloadButton.setOnClickListener(v -> {
            Tools.swapFragment(requireActivity(), DownloadFragment.class, DownloadFragment.TAG, null);
        });
        view.findViewById(R.id.custom_skin_button).setOnClickListener(v -> showSkinDialog());
        view.findViewById(R.id.server_button).setOnClickListener(v ->
                new git.artdeell.mojo.altare.ServerPanel(requireActivity()).show());
        mCustomControlButton.setOnClickListener(v -> startActivity(new Intent(requireContext(), CustomControlsActivity.class)));
        mInstallJarButton.setOnClickListener(v -> runInstallerWithConfirmation());
        mEditProfileButton.setOnClickListener(v -> mVersionSpinner.openProfileEditor(requireActivity()));

        mPlayButton.setOnClickListener(v -> ExtraCore.setValue(ExtraConstants.LAUNCH_GAME, true));

        mShareLogsButton.setOnClickListener((v) -> shareLog(requireContext()));

        mOpenDirectoryButton.setOnClickListener((v)-> openGameDirectory(v.getContext()));


        mNewsButton.setOnLongClickListener((v)->{
            Tools.swapFragment(requireActivity(), GamepadMapperFragment.class, GamepadMapperFragment.TAG, null);
            return true;
        });
    }

    private void openGameDirectory(Context context) {
        Instance instance = Instances.loadSelectedInstance();
        if(instance == null) {
            Toast.makeText(context, R.string.no_instance, Toast.LENGTH_LONG).show();
            return;
        }
        File gameDirectory = instance.getGameDirectory();
        if(FileUtils.ensureDirectorySilently(gameDirectory)) {
            openPath(context, gameDirectory, false);
        }else {
            Toast.makeText(context, R.string.gamedir_open_failed, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        ExtraCore.setValue(ExtraConstants.REFRESH_ACCOUNT_SPINNER, true);
    }

    private void runInstallerWithConfirmation() {
        if(!ProgressLayout.ensureNoOngoingTasks(requireContext())) return;
        mModInstallerLauncher.launch(null);
    }
}
