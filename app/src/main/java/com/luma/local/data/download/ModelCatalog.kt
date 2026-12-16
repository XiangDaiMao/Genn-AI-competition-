package com.luma.local.data.download

import com.luma.local.util.AppLanguage

/**
 * 内置的可下载模型目录。
 *
 * 收录规则（防止把未核验的文件当成可信模型下发）：
 * - `.litertlm` 条目：LiteRT-LM 官方格式，文件大小与 SHA-256 已通过 Hugging Face 与 ModelScope
 *   两边的仓库元数据核对，三个下载源提供的是同一份文件；
 * - `.gguf` 条目：由内置 llama.cpp 运行，文件头 `general.architecture` 必须是预编译推理库已包含的架构；
 *   若只在部分下载源上完成核验，则用 [CatalogModel.sourceIds] 限定可用源，其余源不参与下载与回退。
 */
data class CatalogModel(
    val id: String,
    val displayName: String,
    val repo: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    private val descriptionZh: String,
    private val descriptionEn: String,
    val recommended: Boolean = false,
    /** 允许使用的下载源 id；为空表示全部下载源均已核验。 */
    val sourceIds: Set<String> = emptySet(),
) {
    val description: String get() = AppLanguage.tr(descriptionZh, descriptionEn)

    /** 该下载源是否可用于本模型（已核验 SHA-256）。 */
    fun supports(source: DownloadSource): Boolean = sourceIds.isEmpty() || source.id in sourceIds
}

enum class SourceKind {
    HUGGING_FACE,
    MODELSCOPE,
}

data class DownloadSource(
    val id: String,
    private val labelZh: String,
    private val labelEn: String,
    val baseUrl: String,
    val kind: SourceKind,
    private val noteZh: String,
    private val noteEn: String,
) {
    val label: String get() = AppLanguage.tr(labelZh, labelEn)
    val note: String get() = AppLanguage.tr(noteZh, noteEn)
}

object ModelCatalog {

    /** 默认下载源：国内可直连的 HF-Mirror。 */
    const val DEFAULT_SOURCE_ID = "hf-mirror"

    val sources: List<DownloadSource> = listOf(
        DownloadSource(
            id = "hf-mirror",
            labelZh = "HF-Mirror 镜像",
            labelEn = "HF-Mirror",
            baseUrl = "https://hf-mirror.com",
            kind = SourceKind.HUGGING_FACE,
            noteZh = "国内推荐，文件与 Hugging Face 官方完全一致",
            noteEn = "Recommended in mainland China; identical files to Hugging Face",
        ),
        DownloadSource(
            id = "hf",
            labelZh = "Hugging Face 官方",
            labelEn = "Hugging Face",
            baseUrl = "https://huggingface.co",
            kind = SourceKind.HUGGING_FACE,
            noteZh = "海外直连，中国大陆可能需要代理",
            noteEn = "Direct global access (may require proxy in mainland China)",
        ),
        DownloadSource(
            id = "modelscope",
            labelZh = "ModelScope 魔搭",
            labelEn = "ModelScope",
            baseUrl = "https://modelscope.cn/models",
            kind = SourceKind.MODELSCOPE,
            noteZh = "国内直连，已验证 .litertlm 文件的 SHA-256 与官方一致",
            noteEn = "Direct access in China; verified matching SHA-256 checksums",
        ),
    )

    val models: List<CatalogModel> = listOf(
        CatalogModel(
            id = "gemma-4-e2b",
            displayName = "Gemma 4 E2B",
            repo = "litert-community/gemma-4-E2B-it-litert-lm",
            fileName = "gemma-4-E2B-it.litertlm",
            sizeBytes = 2_588_147_712L,
            sha256 = "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c",
            descriptionZh = "通用对话版本，2.4 GB，适合大多数手机。",
            descriptionEn = "General chat edition, 2.4 GB. Suitable for most phones.",
            recommended = true,
        ),
        CatalogModel(
            id = "gemma-4-e2b-gpu",
            displayName = "Gemma 4 E2B · GPU",
            repo = "litert-community/gemma-4-E2B-it-litert-lm",
            fileName = "gemma-4-E2B-it-gpu.litertlm",
            sizeBytes = 2_008_432_640L,
            sha256 = "a53a59001894c58e6bdb5b9b227709f91a2e3e556baa7d85acf9c55402ba5cf5",
            descriptionZh = "GPU 优化版本，1.9 GB，适合支持 GPU 加速的设备。",
            descriptionEn = "GPU-optimized edition, 1.9 GB. Best for devices with GPU acceleration.",
        ),
        CatalogModel(
            id = "gemma-4-e4b",
            displayName = "Gemma 4 E4B",
            repo = "litert-community/gemma-4-E4B-it-litert-lm",
            fileName = "gemma-4-E4B-it.litertlm",
            sizeBytes = 3_659_530_240L,
            sha256 = "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0",
            descriptionZh = "参数更多，效果更好，3.4 GB，建议 8 GB 以上内存设备。",
            descriptionEn = "Larger & more capable, 3.4 GB. Recommended for 8 GB+ RAM devices.",
        ),
        // ---------- 国产开放权重（可本地部署，GGUF，由内置 llama.cpp 运行） ----------
        // 核验方式（2026-11-26）：ModelScope 仓库文件接口返回的 Size / Sha256；另取文件头确认
        // general.architecture，并在预编译的 libluma_llama.so（arm64-v8a / x86_64）中确认存在同名架构。
        // HF-Mirror 上未能取到同一文件，因此仅开放 modelscope 源。
        CatalogModel(
            id = "qwen35-0.8b-q4km",
            displayName = "Qwen3.5-0.8B · Q4_K_M",
            repo = "unsloth/Qwen3.5-0.8B-GGUF",
            fileName = "Qwen3.5-0.8B-Q4_K_M.gguf",
            sizeBytes = 532_517_120L,
            sha256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
            descriptionZh = "国产开放权重（Apache 2.0），508 MB，架构 qwen35。仅 ModelScope 源。",
            descriptionEn = "Chinese open weights (Apache 2.0), 508 MB, qwen35 architecture. ModelScope source only.",
            sourceIds = setOf("modelscope"),
        ),
        CatalogModel(
            id = "minicpm5-1b-q4km",
            displayName = "MiniCPM5-1B · Q4_K_M",
            repo = "OpenBMB/MiniCPM5-1B-GGUF",
            fileName = "MiniCPM5-1B-Q4_K_M.gguf",
            sizeBytes = 688_065_920L,
            sha256 = "81b64d05a23b17b34c475f42b3e72fbde62d4b92cc34541f7a8031d0752deafa",
            descriptionZh = "国产端侧 Agent 模型（面壁，Apache 2.0），656 MB，架构 llama。仅 ModelScope 源。",
            descriptionEn = "Chinese on-device agent model (OpenBMB, Apache 2.0), 656 MB, llama architecture. ModelScope source only.",
            sourceIds = setOf("modelscope"),
        ),
    )

    fun sourceById(id: String): DownloadSource =
        sources.firstOrNull { it.id == id } ?: sources.first()

    fun modelById(id: String): CatalogModel? = models.firstOrNull { it.id == id }

    fun downloadUrl(model: CatalogModel, source: DownloadSource): String =
        when (source.kind) {
            SourceKind.HUGGING_FACE -> "${source.baseUrl}/${model.repo}/resolve/main/${model.fileName}"
            SourceKind.MODELSCOPE -> "${source.baseUrl}/${model.repo}/resolve/master/${model.fileName}"
        }
}
