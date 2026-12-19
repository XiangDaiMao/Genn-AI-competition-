import Foundation

enum ModelDownloadSource: String, CaseIterable, Identifiable {
    case mirror, huggingFace, modelScope

    var id: Self { self }

    var title: String {
        switch self {
        case .mirror: "HF-Mirror 镜像"
        case .huggingFace: "Hugging Face 官方"
        case .modelScope: "ModelScope 魔搭"
        }
    }
}

struct CatalogModel: Identifiable, Sendable {
    let id: String
    let name: String
    let summary: String
    let repository: String
    let revision: String
    let filename: String
    let byteCount: Int64
    let sha256: String
    var format: LocalModel.Format = .gguf
    /// 若指定则覆盖默认源策略（如部分国产 GGUF 仅在 ModelScope 核验通过）。
    var allowedSources: [ModelDownloadSource]? = nil

    var downloadURL: URL {
        downloadURL(from: allowedSources?.first ?? .huggingFace)
    }

    func downloadURL(from source: ModelDownloadSource) -> URL {
        let base: String
        let branch: String
        switch source {
        case .mirror:
            base = "https://hf-mirror.com"
            branch = revision
        case .huggingFace:
            base = "https://huggingface.co"
            branch = revision
        case .modelScope:
            base = "https://modelscope.cn/models"
            branch = "master"
        }
        return URL(string: base)!
            .appending(path: repository)
            .appending(path: "resolve")
            .appending(path: branch)
            .appending(path: filename)
    }

    func downloadSources(preferred: ModelDownloadSource) -> [ModelDownloadSource] {
        let supported: [ModelDownloadSource]
        if let allowedSources, !allowedSources.isEmpty {
            supported = allowedSources
        } else {
            supported = format == .litertlm ? [.mirror, .huggingFace, .modelScope] : [.huggingFace, .mirror]
        }
        guard supported.contains(preferred) else { return supported }
        return [preferred] + supported.filter { $0 != preferred }
    }

    static let entries: [CatalogModel] = [
        CatalogModel(
            id: "smollm2-135m-q4km", name: "SmolLM2 135M", summary: "轻量英文模型，适合先体验本地聊天。",
            repository: "bartowski/SmolLM2-135M-Instruct-GGUF",
            revision: "09816acd5d99df7be770d85ea30822623dab342c",
            filename: "SmolLM2-135M-Instruct-Q4_K_M.gguf", byteCount: 105_454_432,
            sha256: "2e8040ceae7815abe0dcb3540b9995eaa1fa0d2ca9e797d0a635ae4433c68c2d"
        ),
        CatalogModel(
            id: "qwen25-05b-q4km", name: "Qwen2.5 0.5B", summary: "支持中文和英文，需要更多存储空间。",
            repository: "Qwen/Qwen2.5-0.5B-Instruct-GGUF",
            revision: "9217f5db79a29953eb74d5343926648285ec7e67",
            filename: "qwen2.5-0.5b-instruct-q4_k_m.gguf", byteCount: 491_400_032,
            sha256: "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
        ),
        // 以下两个国产开放权重 GGUF 仅在 ModelScope 核验通过（hf-mirror.com 返回 404），详见 docs/competition/models.md。
        CatalogModel(
            id: "qwen35-0.8b-q4km", name: "Qwen3.5 0.8B", summary: "国产端侧首选，Apache 2.0，仅 ModelScope 源（约 508 MiB）。",
            repository: "unsloth/Qwen3.5-0.8B-GGUF", revision: "master",
            filename: "Qwen3.5-0.8B-Q4_K_M.gguf", byteCount: 532_517_120,
            sha256: "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
            allowedSources: [.modelScope]
        ),
        CatalogModel(
            id: "minicpm5-1b-q4km", name: "MiniCPM5 1B", summary: "面壁端侧 Agent 模型，Apache 2.0，仅 ModelScope 源（约 656 MiB）。",
            repository: "OpenBMB/MiniCPM5-1B-GGUF", revision: "master",
            filename: "MiniCPM5-1B-Q4_K_M.gguf", byteCount: 688_065_920,
            sha256: "81b64d05a23b17b34c475f42b3e72fbde62d4b92cc34541f7a8031d0752deafa",
            allowedSources: [.modelScope]
        ),
        CatalogModel(
            id: "gemma-4-e2b", name: "Gemma 4 E2B", summary: "通用对话版本，2.4 GB。",
            repository: "litert-community/gemma-4-E2B-it-litert-lm", revision: "main",
            filename: "gemma-4-E2B-it.litertlm", byteCount: 2_588_147_712,
            sha256: "181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c", format: .litertlm
        ),
        CatalogModel(
            id: "gemma-4-e2b-gpu", name: "Gemma 4 E2B · GPU", summary: "GPU 优化版本，1.9 GB。",
            repository: "litert-community/gemma-4-E2B-it-litert-lm", revision: "main",
            filename: "gemma-4-E2B-it-gpu.litertlm", byteCount: 2_008_432_640,
            sha256: "a53a59001894c58e6bdb5b9b227709f91a2e3e556baa7d85acf9c55402ba5cf5", format: .litertlm
        ),
        CatalogModel(
            id: "gemma-4-e4b", name: "Gemma 4 E4B", summary: "更大的模型，3.4 GB。",
            repository: "litert-community/gemma-4-E4B-it-litert-lm", revision: "main",
            filename: "gemma-4-E4B-it.litertlm", byteCount: 3_659_530_240,
            sha256: "0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0", format: .litertlm
        )
    ]
}
