/*
 * Forked from:
 * https://gitlab.com/ReVanced/revanced-patches/-/blob/main/patches/src/main/kotlin/app/revanced/patches/tiktok/misc/spoof/sim/SpoofSimPatch.kt
 */

package app.morphe.patches.tiktok.misc.spoof.sim

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.patch.stringOption
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.SettingsStatusLoadFingerprint
import app.morphe.patches.tiktok.misc.settings.settingsPatch
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.indexOfFirstInstructionOrThrow
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS_DESCRIPTOR = "Lapp/morphe/extension/tiktok/spoof/sim/SpoofSimPatch;"
private const val SETTINGS_CLASS_DESCRIPTOR = "Lapp/morphe/extension/tiktok/settings/Settings;"

/**
 * Country presets shown in the manager while patching.
 *
 * Must stay in sync with:
 * extensions/tiktok/src/main/java/app/morphe/extension/tiktok/spoof/sim/SimPresets.java
 *
 * Value format: iso|mccMnc|operatorName
 */
private val SIM_PRESET_VALUES = linkedMapOf(
    "United States" to "us|310260|T-Mobile",
    "United Kingdom" to "gb|23430|EE",
    "Canada" to "ca|302720|Rogers",
    "Russia" to "ru|25001|MTS",
    "Germany" to "de|26201|Telekom.de",
    "France" to "fr|20801|Orange",
    "Italy" to "it|22201|TIM",
    "Spain" to "es|21407|Movistar",
    "Netherlands" to "nl|20408|KPN",
    "Poland" to "pl|26003|Orange",
    "Portugal" to "pt|26806|MEO",
    "Belgium" to "be|20601|Proximus",
    "Switzerland" to "ch|22801|Swisscom",
    "Austria" to "at|23201|A1",
    "Sweden" to "se|24001|Telia",
    "Norway" to "no|24201|Telenor",
    "Denmark" to "dk|23801|TDC",
    "Greece" to "gr|20201|Cosmote",
    "Ukraine" to "ua|25503|Kyivstar",
    "Romania" to "ro|22610|Orange",
    "Czech Republic" to "cz|23001|T-Mobile",
    "Hungary" to "hu|21630|Magyar Telekom",
    "Ireland" to "ie|27201|Vodafone",
    "Turkey" to "tr|28601|Turkcell",
    "United Arab Emirates" to "ae|42402|Etisalat",
    "Saudi Arabia" to "sa|42001|stc",
    "Qatar" to "qa|42701|Ooredoo",
    "Kuwait" to "kw|41902|Zain",
    "Oman" to "om|42202|Omantel",
    "Jordan" to "jo|41601|Zain",
    "Iraq" to "iq|41820|Zain",
    "Lebanon" to "lb|41501|Alfa",
    "Egypt" to "eg|60202|Vodafone",
    "Morocco" to "ma|60401|Maroc Telecom",
    "Algeria" to "dz|60301|Mobilis",
    "Tunisia" to "tn|60502|Tunisie Telecom",
    "India" to "in|405840|Jio",
    "Pakistan" to "pk|41001|Jazz",
    "Bangladesh" to "bd|47001|Grameenphone",
    "Sri Lanka" to "lk|41302|Dialog",
    "Nepal" to "np|42902|Ncell",
    "Indonesia" to "id|51010|Telkomsel",
    "Philippines" to "ph|51503|Smart",
    "Thailand" to "th|52003|AIS",
    "Vietnam" to "vn|45204|Viettel",
    "Malaysia" to "my|50212|Maxis",
    "Singapore" to "sg|52501|Singtel",
    "Hong Kong" to "hk|45400|CSL",
    "Taiwan" to "tw|46692|Chunghwa Telecom",
    "Japan" to "jp|44010|NTT DOCOMO",
    "South Korea" to "kr|45005|SK Telecom",
    "Australia" to "au|50501|Telstra",
    "New Zealand" to "nz|53005|Spark",
    "Brazil" to "br|72410|Vivo",
    "Mexico" to "mx|334020|Telcel",
    "Argentina" to "ar|722310|Claro",
    "Colombia" to "co|732101|Claro",
    "Chile" to "cl|73001|Entel",
    "Peru" to "pe|71610|Claro",
    "South Africa" to "za|65501|Vodacom",
    "Nigeria" to "ng|62130|MTN",
    "Kenya" to "ke|63902|Safaricom",
    "Ghana" to "gh|62001|MTN",
    "Ethiopia" to "et|63601|Ethio Telecom",
)

private data class SimSpoofDetails(
    val iso: String,
    val mccMnc: String,
    val operatorName: String,
)

private val SIM_SPOOF_DEFAULTS = SimSpoofDetails("us", "310260", "T-Mobile")

private fun String.smaliEscape() = replace("\\", "\\\\").replace("\"", "\\\"")

/**
 * Locates the setting constructor inside `Settings.<clinit>` for a static setting field,
 * and the register holding the default value passed to that constructor.
 */
private fun MutableMethod.findSettingConstructor(fieldName: String): Pair<Int, Int> {
    val sputIndex = indexOfFirstInstructionOrThrow {
        opcode == Opcode.SPUT_OBJECT &&
            getReference<FieldReference>()?.definingClass == SETTINGS_CLASS_DESCRIPTOR &&
            getReference<FieldReference>()?.name == fieldName
    }
    val instanceRegister = getInstruction<OneRegisterInstruction>(sputIndex).registerA

    val newInstanceIndex = indexOfFirstInstructionReversedOrThrow(sputIndex - 1) {
        opcode == Opcode.NEW_INSTANCE &&
            (this as? OneRegisterInstruction)?.registerA == instanceRegister
    }
    val initIndex = indexOfFirstInstructionOrThrow(newInstanceIndex + 1) {
        opcode == Opcode.INVOKE_DIRECT &&
            getReference<MethodReference>()?.name == "<init>"
    }
    // The default value is always the second constructor parameter
    // (BooleanSetting: (String, Boolean[, boolean]), StringSetting: (String, String)).
    // Note: this smali fork exposes only registerC..registerG, where registerC is the
    // FIRST register of the list (the `this`/new-instance register), so the second
    // parameter is registerE.
    val valueRegister = getInstruction<Instruction35c>(initIndex).registerE

    return initIndex to valueRegister
}

/**
 * Bakes a new default value into `Settings.<clinit>` for a static setting field by
 * loading the value into the constructor's default register right before the call.
 *
 * The value is inserted (not written over the original load), because dexed `<clinit>`
 * code reuses registers across settings and the original load may be shared by
 * several setting constructors.
 */
private fun MutableMethod.insertSettingDefault(fieldName: String, smali: (valueRegister: Int) -> String) {
    val (initIndex, valueRegister) = findSettingConstructor(fieldName)
    addInstruction(initIndex, smali(valueRegister))
}

private fun MutableMethod.configureSimSpoofDefaults(details: SimSpoofDetails, enabled: Boolean) {
    if (enabled) {
        insertSettingDefault("SIM_SPOOF") { register ->
            "sget-object v$register, Ljava/lang/Boolean;->TRUE:Ljava/lang/Boolean;"
        }
    }

    insertSettingDefault("SIM_SPOOF_ISO") { register ->
        "const-string v$register, \"${details.iso.smaliEscape()}\""
    }
    insertSettingDefault("SIMSPOOF_MCCMNC") { register ->
        "const-string v$register, \"${details.mccMnc.smaliEscape()}\""
    }
    insertSettingDefault("SIMSPOOF_OP_NAME") { register ->
        "const-string v$register, \"${details.operatorName.smaliEscape()}\""
    }
}

@Suppress("unused")
val simSpoofPatch = bytecodePatch(
    name = "SIM spoof",
    description = "Spoofs SIM country and operator information retrieved by TikTok, with country presets for easier setup.",
    default = true,
) {
    dependsOn(
        sharedExtensionPatch,
        settingsPatch,
    )

    compatibleWith(*AppCompatibilities.tiktok4623())

    val simSpoofEnabledOption = booleanOption(
        key = "simSpoofEnabled",
        default = true,
        title = "Enable SIM spoof",
        description = "Spoofs the selected SIM details out of the box after patching. Can be turned off later in the Metra settings menu.",
    )
    val simCountryPresetOption = stringOption(
        key = "simCountryPreset",
        default = "us|310260|T-Mobile",
        values = SIM_PRESET_VALUES,
        title = "SIM country preset",
        description = "Country preset to spoof. The ISO, MCC/MNC, and operator name fields below override the preset when filled in.",
    )
    val simCountryIsoOption = stringOption(
        key = "simCountryIso",
        default = "",
        title = "Country ISO",
        description = "Two-letter country ISO code (for example us, gb, de). Leave empty to use the selected preset.",
    )
    val simMccMncOption = stringOption(
        key = "simMccMnc",
        default = "",
        title = "Operator MCC/MNC",
        description = "Operator MCC/MNC (for example 310260). Leave empty to use the selected preset.",
    )
    val simOperatorNameOption = stringOption(
        key = "simOperatorName",
        default = "",
        title = "Operator name",
        description = "Operator name (for example T-Mobile). Leave empty to use the selected preset.",
    )

    execute {
        val replacements = mapOf(
            "getSimCountryIso" to "getCountryIso",
            "getNetworkCountryIso" to "getCountryIso",
            "getSimOperator" to "getOperator",
            "getNetworkOperator" to "getOperator",
            "getSimOperatorName" to "getOperatorName",
            "getNetworkOperatorName" to "getOperatorName",
        )

        val patchesByMethod = linkedMapOf<Method, ArrayDeque<Pair<Int, String>>>()
        classDefForEach { classDef ->
            for (method in classDef.methods) {
                val implementation = method.implementation ?: continue
                implementation.instructions.forEachIndexed { index, instruction ->
                    if (
                        instruction.opcode != Opcode.INVOKE_VIRTUAL &&
                        instruction.opcode != Opcode.INVOKE_VIRTUAL_RANGE
                    ) return@forEachIndexed

                    val methodReference = instruction.getReference<MethodReference>()
                        ?: return@forEachIndexed
                    val replacement = when {
                        methodReference.definingClass == "Landroid/telephony/TelephonyManager;" ->
                            replacements[methodReference.name]
                        methodReference.definingClass.startsWith("Landroid/telephony/CellIdentity") &&
                            methodReference.name == "getMccString" -> "getMcc"
                        methodReference.definingClass.startsWith("Landroid/telephony/CellIdentity") &&
                            methodReference.name == "getMncString" -> "getMnc"
                        else -> null
                    }
                    if (replacement == null || methodReference.returnType != "Ljava/lang/String;") {
                        return@forEachIndexed
                    }
                    patchesByMethod.getOrPut(method) { ArrayDeque() }.add(index to replacement)
                }
            }
        }

        patchesByMethod.forEach { (method, patches) ->
            val mutableMethod = mutableClassDefBy(method.definingClass).findMutableMethodOf(method)
            while (patches.isNotEmpty()) {
                val (index, replacement) = patches.removeLast()
                val resultRegister = mutableMethod.getInstruction<OneRegisterInstruction>(index + 1).registerA

                mutableMethod.addInstructions(
                    index + 2,
                    """
                        invoke-static { v$resultRegister }, $EXTENSION_CLASS_DESCRIPTOR->$replacement(Ljava/lang/String;)Ljava/lang/String;
                        move-result-object v$resultRegister
                    """,
                )
            }
        }

        SettingsStatusLoadFingerprint.method.addInstruction(
            0,
            "invoke-static {}, Lapp/morphe/extension/tiktok/settings/SettingsStatus;->enableSimSpoof()V",
        )

        val presetParts = (simCountryPresetOption.value ?: "").split('|', limit = 3)
        val preset = if (presetParts.size == 3) {
            SimSpoofDetails(presetParts[0], presetParts[1], presetParts[2])
        } else {
            SIM_SPOOF_DEFAULTS
        }
        val details = SimSpoofDetails(
            iso = simCountryIsoOption.value?.takeIf { it.isNotBlank() } ?: preset.iso,
            mccMnc = simMccMncOption.value?.takeIf { it.isNotBlank() } ?: preset.mccMnc,
            operatorName = simOperatorNameOption.value?.takeIf { it.isNotBlank() } ?: preset.operatorName,
        )

        mutableClassDefBy(SETTINGS_CLASS_DESCRIPTOR)
            .methods
            .first { it.name == "<clinit>" }
            .configureSimSpoofDefaults(details, simSpoofEnabledOption.value == true)
    }
}
