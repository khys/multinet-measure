package io.github.khys.multinetmeasure;

/**
 * ビルドバリアントの切替。
 * 公開版 APK（build-public.sh）では Cloudflare 測定を無効化する
 * （speed.cloudflare.com の非公式エンドポイント利用のため、公開配布物には含めない）。
 * Play 内部テスト版・通常ビルドでは有効。
 */
final class BuildVariant {
    static final boolean CLOUDFLARE_ENABLED = true;

    private BuildVariant() {
    }
}
