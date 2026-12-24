package io.github.khys.multinetmeasure;

/**
 * ビルドバリアントの切替。
 * Cloudflare 測定は speed.cloudflare.com の非公式エンドポイント利用のため、
 * 既定では無効。build-full.sh でビルドした場合のみ有効になる。
 */
final class BuildVariant {
    static final boolean CLOUDFLARE_ENABLED = false;

    private BuildVariant() {
    }
}
