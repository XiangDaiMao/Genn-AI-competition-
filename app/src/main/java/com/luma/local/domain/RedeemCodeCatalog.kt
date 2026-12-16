package com.luma.local.domain

/**
 * 本地兑换码码表（单一 object，UI 与校验逻辑不得在他处硬编码码值）。
 *
 * 格式定稿（架构 §1.7）：
 * - 会员码 `LUMA-XXXX-XXXX-XXXX`，PRO 码 `LUMAP-XXXX-XXXX-XXXX`；
 * - 字符集 `A-Z 2-9` 去除易混字符 `0 / 1 / O / I`；
 * - 输入侧自动 `trim().uppercase()`，不做 0→O 等容错映射（提示文案注明即可）。
 *
 * 内置示例码仅供体验（客户端可见）；正式码由作者在此单点增删。
 */
object RedeemCodeCatalog {

    /** 单段字符集：大写字母（去 O/I）+ 数字 2-9。 */
    private const val SEGMENT = "[A-HJ-NP-Z2-9]{4}"
    private val MEMBER_REGEX = Regex("LUMA-$SEGMENT-$SEGMENT-$SEGMENT")
    private val PRO_REGEX = Regex("LUMAP-$SEGMENT-$SEGMENT-$SEGMENT")

    /** 码 → 等级。增删兑换码只改这里。 */
    private val CODES: Map<String, MembershipLevel> = mapOf(
        // MEMBER 示例码
        "LUMA-A2C3-D5F6-H7J8" to MembershipLevel.MEMBER,
        "LUMA-K4M6-P7Q9-R2S5" to MembershipLevel.MEMBER,
        "LUMA-T3U6-V8W9-X4Y7" to MembershipLevel.MEMBER,
        // PRO 示例码
        "LUMAP-A2C3-D5F6-H7J8" to MembershipLevel.PRO,
        "LUMAP-K4M6-P7Q9-R2S5" to MembershipLevel.PRO,

        // 2026-11-04: 50 MEMBER + 50 PRO local test codes.
        "LUMA-WKXR-3RBA-6FJF" to MembershipLevel.MEMBER,
        "LUMA-CWN9-9VUP-VLTW" to MembershipLevel.MEMBER,
        "LUMA-CLNT-NNUU-TRXA" to MembershipLevel.MEMBER,
        "LUMA-KLNH-DR28-9Z4Q" to MembershipLevel.MEMBER,
        "LUMA-LMEW-5DUT-MTZX" to MembershipLevel.MEMBER,
        "LUMA-NU35-BV3Z-ME2C" to MembershipLevel.MEMBER,
        "LUMA-4FVW-9W7W-WC7E" to MembershipLevel.MEMBER,
        "LUMA-VKEJ-L5BX-AESP" to MembershipLevel.MEMBER,
        "LUMA-TDMZ-ZHTT-NR2N" to MembershipLevel.MEMBER,
        "LUMA-2WKP-25DU-NPFW" to MembershipLevel.MEMBER,
        "LUMA-QAEH-RKEB-6LHR" to MembershipLevel.MEMBER,
        "LUMA-MWAX-NKZ7-RQJD" to MembershipLevel.MEMBER,
        "LUMA-JB3V-8GNK-38WP" to MembershipLevel.MEMBER,
        "LUMA-SW8K-MSJ4-NUGJ" to MembershipLevel.MEMBER,
        "LUMA-VL2M-8M4H-2L5N" to MembershipLevel.MEMBER,
        "LUMA-NPMC-Z9HY-GZUR" to MembershipLevel.MEMBER,
        "LUMA-TGCC-SNTW-E3RB" to MembershipLevel.MEMBER,
        "LUMA-JGGW-8U82-A98E" to MembershipLevel.MEMBER,
        "LUMA-BXFC-6MNC-68ML" to MembershipLevel.MEMBER,
        "LUMA-GNX4-H4UA-VUZU" to MembershipLevel.MEMBER,
        "LUMA-PBCH-S82G-99Q7" to MembershipLevel.MEMBER,
        "LUMA-N4QS-UVWS-8ZS4" to MembershipLevel.MEMBER,
        "LUMA-FYMD-4ZWG-MY5X" to MembershipLevel.MEMBER,
        "LUMA-2KAX-FAZC-VVD5" to MembershipLevel.MEMBER,
        "LUMA-HANK-CEUE-X2KF" to MembershipLevel.MEMBER,
        "LUMA-8JZ9-6J83-TZ7T" to MembershipLevel.MEMBER,
        "LUMA-FV7X-35BM-VM48" to MembershipLevel.MEMBER,
        "LUMA-CXY2-4S9E-PV6A" to MembershipLevel.MEMBER,
        "LUMA-L3C5-MPSR-ES79" to MembershipLevel.MEMBER,
        "LUMA-J64J-EBSH-PMGN" to MembershipLevel.MEMBER,
        "LUMA-DHBZ-GN7L-R6AH" to MembershipLevel.MEMBER,
        "LUMA-75JA-QTKF-PK68" to MembershipLevel.MEMBER,
        "LUMA-SHST-QX44-JMBM" to MembershipLevel.MEMBER,
        "LUMA-R8FB-FUAD-QXXU" to MembershipLevel.MEMBER,
        "LUMA-4T29-QM3E-XJE3" to MembershipLevel.MEMBER,
        "LUMA-Y4CV-5JZ5-MFRY" to MembershipLevel.MEMBER,
        "LUMA-LWKV-5B5Y-9AUV" to MembershipLevel.MEMBER,
        "LUMA-L43Z-YY4L-QVGV" to MembershipLevel.MEMBER,
        "LUMA-WFW8-S4VC-V8BC" to MembershipLevel.MEMBER,
        "LUMA-M47C-A3EX-3QMA" to MembershipLevel.MEMBER,
        "LUMA-DFJY-DNEW-9HRD" to MembershipLevel.MEMBER,
        "LUMA-BEJ2-GVA3-LDJV" to MembershipLevel.MEMBER,
        "LUMA-ABGV-ZQW7-QWHC" to MembershipLevel.MEMBER,
        "LUMA-7RGK-YBTY-PNAQ" to MembershipLevel.MEMBER,
        "LUMA-94T4-Z8QA-C59C" to MembershipLevel.MEMBER,
        "LUMA-NUJ6-W2EL-KMNZ" to MembershipLevel.MEMBER,
        "LUMA-3SKA-YTVW-NXPE" to MembershipLevel.MEMBER,
        "LUMA-LEFT-FBZ3-Z32Q" to MembershipLevel.MEMBER,
        "LUMA-KGQH-VVHZ-DCUX" to MembershipLevel.MEMBER,
        "LUMA-7ZNZ-E99D-KLJH" to MembershipLevel.MEMBER,
        "LUMAP-RJY2-6G2T-9W39" to MembershipLevel.PRO,
        "LUMAP-SSRM-VWSB-5LQZ" to MembershipLevel.PRO,
        "LUMAP-CH3K-RD89-JR89" to MembershipLevel.PRO,
        "LUMAP-NFH2-58DA-NPAS" to MembershipLevel.PRO,
        "LUMAP-4J3J-6DLS-2F8R" to MembershipLevel.PRO,
        "LUMAP-26BH-VS8H-GBRM" to MembershipLevel.PRO,
        "LUMAP-WEF5-YSB7-AJ6L" to MembershipLevel.PRO,
        "LUMAP-UFWJ-JYDY-LFUA" to MembershipLevel.PRO,
        "LUMAP-PSYX-V25N-J2AX" to MembershipLevel.PRO,
        "LUMAP-ZPNZ-CR2M-J2XX" to MembershipLevel.PRO,
        "LUMAP-459F-Z26D-H7VP" to MembershipLevel.PRO,
        "LUMAP-3W6F-LTGA-MXDL" to MembershipLevel.PRO,
        "LUMAP-EKUN-HDSH-6ED7" to MembershipLevel.PRO,
        "LUMAP-22QH-2V3J-X4MA" to MembershipLevel.PRO,
        "LUMAP-Z9UC-C4AD-DZPD" to MembershipLevel.PRO,
        "LUMAP-XGF3-UEHB-XQ9W" to MembershipLevel.PRO,
        "LUMAP-GSSR-BNJZ-EG4M" to MembershipLevel.PRO,
        "LUMAP-XES5-FFFH-LGE4" to MembershipLevel.PRO,
        "LUMAP-SK6D-PBPU-Z5J8" to MembershipLevel.PRO,
        "LUMAP-PDTG-936P-V68Q" to MembershipLevel.PRO,
        "LUMAP-77TZ-44N3-7ZBT" to MembershipLevel.PRO,
        "LUMAP-F28H-3DJK-JK64" to MembershipLevel.PRO,
        "LUMAP-9JN3-DAZL-Q2KP" to MembershipLevel.PRO,
        "LUMAP-84LX-3J2H-RM4Q" to MembershipLevel.PRO,
        "LUMAP-MRAY-7JUP-4APK" to MembershipLevel.PRO,
        "LUMAP-Z9CA-33X2-3MR5" to MembershipLevel.PRO,
        "LUMAP-2B7V-VVMK-VDAJ" to MembershipLevel.PRO,
        "LUMAP-FV4W-HNF7-B2WV" to MembershipLevel.PRO,
        "LUMAP-CX9R-3R4R-HWLL" to MembershipLevel.PRO,
        "LUMAP-XJZ8-YGQJ-P7G3" to MembershipLevel.PRO,
        "LUMAP-KZL5-ZPWT-SYNB" to MembershipLevel.PRO,
        "LUMAP-DP4U-5BWL-VX4K" to MembershipLevel.PRO,
        "LUMAP-35ZJ-R86Y-VQ78" to MembershipLevel.PRO,
        "LUMAP-AFNG-EXMF-P77J" to MembershipLevel.PRO,
        "LUMAP-3E3H-DCGK-BJRL" to MembershipLevel.PRO,
        "LUMAP-KV34-ZNXP-VKR3" to MembershipLevel.PRO,
        "LUMAP-BHYM-8A6X-3RQC" to MembershipLevel.PRO,
        "LUMAP-MTQ2-HW3M-AAUB" to MembershipLevel.PRO,
        "LUMAP-J8VN-PF8M-HF85" to MembershipLevel.PRO,
        "LUMAP-5KUZ-4WB5-RAYZ" to MembershipLevel.PRO,
        "LUMAP-TWQH-TD4X-NLWQ" to MembershipLevel.PRO,
        "LUMAP-Z38C-ZRJS-YZU9" to MembershipLevel.PRO,
        "LUMAP-BR89-JV7F-SVRW" to MembershipLevel.PRO,
        "LUMAP-X4PF-7CRE-4WEC" to MembershipLevel.PRO,
        "LUMAP-SSXJ-WUMJ-AMKY" to MembershipLevel.PRO,
        "LUMAP-A2HA-A4SP-KD3T" to MembershipLevel.PRO,
        "LUMAP-ZY7W-9HD6-ZCVM" to MembershipLevel.PRO,
        "LUMAP-58D4-CEN8-H69B" to MembershipLevel.PRO,
        "LUMAP-ZYLM-3S4C-A2VJ" to MembershipLevel.PRO,
        "LUMAP-6JGC-Q4F8-L2QS" to MembershipLevel.PRO,
    )

    /**
     * 校验顺序：格式正则 → 前缀定级 → 码表查存在 → 已用集合查重放。
     * 纯函数；持久化（写等级 + 作废集）由 `SettingsRepository.redeemCode` 负责。
     */
    fun validate(rawCode: String, usedCodes: Set<String>): RedeemResult {
        val code = rawCode.trim().uppercase()
        val level = when {
            PRO_REGEX.matches(code) -> MembershipLevel.PRO
            MEMBER_REGEX.matches(code) -> MembershipLevel.MEMBER
            else -> return RedeemResult.Invalid
        }
        if (CODES[code] != level) return RedeemResult.Invalid
        return if (code in usedCodes) RedeemResult.AlreadyUsed else RedeemResult.Success(level)
    }
}
