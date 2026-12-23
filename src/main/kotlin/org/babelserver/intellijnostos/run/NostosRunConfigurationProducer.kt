package org.babelserver.intellijnostos.run

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.openapi.util.Ref
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import org.babelserver.intellijnostos.NostosFile

class NostosRunConfigurationProducer : LazyRunConfigurationProducer<NostosRunConfiguration>() {

    override fun getConfigurationFactory(): ConfigurationFactory =
        NostosConfigurationType.getInstance().configurationFactories[0]

    override fun setupConfigurationFromContext(
        configuration: NostosRunConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>
    ): Boolean {
        val target = targetOf(context) ?: return false
        val bin = target.bin

        configuration.scriptPath = target.file.path
        configuration.binName = bin?.name ?: ""
        configuration.workingDirectory =
            (if (bin != null) NostosBinDiscovery.projectRoot(target.file)?.path else null)
                ?: context.project.basePath
                ?: ""
        configuration.name = bin?.name ?: target.file.nameWithoutExtension
        return true
    }

    override fun isConfigurationFromContext(
        configuration: NostosRunConfiguration,
        context: ConfigurationContext
    ): Boolean {
        val target = targetOf(context) ?: return false
        return configuration.scriptPath == target.file.path &&
            configuration.binName == (target.bin?.name ?: "")
    }

    private class Target(val file: VirtualFile, val bin: NostosBin?)

    /**
     * What running the file in [context] means: the `[[bin]]` entry point it
     * hosts, or else the file itself if it has a `main`. Null if it has neither.
     */
    private fun targetOf(context: ConfigurationContext): Target? {
        val psiFile = context.psiLocation?.containingFile as? NostosFile ?: return null
        val file = psiFile.virtualFile ?: return null
        val bin = NostosBinDiscovery.preferredBin(NostosBinDiscovery.binsInModule(file))
        if (bin == null && !psiFile.hasMain()) return null
        return Target(file, bin)
    }
}
