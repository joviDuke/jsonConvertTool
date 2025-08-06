package com.jovi.json2entitytools
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.ui.Messages
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiManager
import java.util.*

class Json2Kit : AnAction() {

    override fun actionPerformed(e: AnActionEvent) {
        val editor = e.getData(PlatformDataKeys.EDITOR) ?: return
        val project = e.getData(PlatformDataKeys.PROJECT) ?: return

        val selectionModel = editor.selectionModel
        val selectedText = selectionModel.selectedText?.trim()

        if (selectedText.isNullOrEmpty()) {
            Messages.showInfoMessage("请先选择JSON文本", "提示")
            return
        }

        try {
            val className = Messages.showInputDialog(
                project,
                "请输入类名",
                "类名",
                Messages.getQuestionIcon(),
                "MyClass",
                null
            )?.trim()

            if (className.isNullOrEmpty()) return

            val dartCode = convertJsonToDart(selectedText, className)
            saveDartCodeToFile(project, dartCode, className)
        } catch (ex: Exception) {
            Messages.showErrorDialog("JSON解析失败: ${ex.message}", "错误")
        }
    }

    private fun convertJsonToDart(json: String, className: String): String {
        val jsonMap = parseJson(json)
        val dartCode = StringBuilder()

        // 生成类定义
        dartCode.append("class $className {\n\n")

        // 生成属性
        generateProperties(jsonMap, dartCode)
        dartCode.append("\n")

        // 生成构造函数
        generateConstructor(className, jsonMap, dartCode)
        dartCode.append("\n")

        // 生成fromJson方法
        generateFromJson(className, jsonMap, dartCode)
        dartCode.append("\n")

        // 生成toJson方法
        generateToJson(jsonMap, dartCode)

        dartCode.append("}\n")
        return dartCode.toString()
    }

    private fun parseJson(json: String): Map<String, Any> {
        return try {
            val trimmedJson = json.trim()
            when {
                trimmedJson.startsWith("{") -> parseJsonObject(trimmedJson)
                trimmedJson.startsWith("[") -> mapOf("items" to parseJsonArray(trimmedJson))
                else -> throw IllegalArgumentException("不支持的JSON格式")
            }
        } catch (e: Exception) {
            throw RuntimeException("JSON解析错误: ${e.message}", e)
        }
    }

    private fun parseJsonObject(json: String): Map<String, Any> {
        val map = LinkedHashMap<String, Any>()
        val trimmedJson = json.trim()
        if (trimmedJson.length <= 2) return map // 空对象

        val content = trimmedJson.substring(1, trimmedJson.lastIndex) // 去掉大括号
        val pairs = content.split(Regex(",(?=([^\"]*\"[^\"]*\")*[^\"]*$)")) // 处理引号内的逗号

        for (pair in pairs) {
            val keyValue = pair.split(Regex(":(?=([^\"]*\"[^\"]*\")*[^\"]*$)"), 2) // 按冒号分割键值对
            if (keyValue.size == 2) {
                val key = keyValue[0].trim().replace(Regex("\""), "")
                val value = keyValue[1].trim()

                when {
                    value.startsWith("{") -> map[key] = parseJsonObject(value)
                    value.startsWith("[") -> map[key] = parseJsonArray(value)
                    value == "null" -> map[key] = null as Any
                    value == "true" || value == "false" -> map[key] = value.toBoolean()
                    value.matches(Regex("^\\d+(\\.\\d+)?$")) -> {
                        if (value.contains(".")) map[key] = value.toDouble()
                        else map[key] = value.toInt()
                    }
                    else -> {
                        // 字符串类型，去掉引号
                        map[key] = value.replace(Regex("^\"|\"$"), "")
                    }
                }
            }
        }
        return map
    }

    private fun parseJsonArray(json: String): List<Any> {
        val list = mutableListOf<Any>()
        val trimmedJson = json.trim()
        if (trimmedJson.length <= 2) return list // 空数组

        val content = trimmedJson.substring(1, trimmedJson.lastIndex) // 去掉方括号
        if (content.isEmpty()) return list

        val elements = content.split(Regex(",(?=([^\"]*\"[^\"]*\")*[^\"]*$)")) // 处理引号内的逗号

        for (element in elements) {
            val trimmedElement = element.trim()
            when {
                trimmedElement.startsWith("{") -> list.add(parseJsonObject(trimmedElement))
                trimmedElement.startsWith("[") -> list.add(parseJsonArray(trimmedElement))
                trimmedElement == "null" -> list.add(null as Any)
                trimmedElement == "true" || trimmedElement == "false" -> list.add(trimmedElement.toBoolean())
                trimmedElement.matches(Regex("^\\d+(\\.\\d+)?$")) -> {
                    if (trimmedElement.contains(".")) list.add(trimmedElement.toDouble())
                    else list.add(trimmedElement.toInt())
                }
                else -> {
                    // 字符串类型，去掉引号
                    list.add(trimmedElement.replace(Regex("^\"|\"$"), ""))
                }
            }
        }
        return list
    }

    private fun generateProperties(jsonMap: Map<String, Any>, dartCode: StringBuilder) {
        for ((key, value) in jsonMap) {
            val type = getDartType(value)
            dartCode.append("  final $type $key;\n")
        }
    }

    private fun getDartType(value: Any?): String {
        return when {
            value == null -> "dynamic"
            value is String -> "String"
            value is Number -> "num"
            value is Boolean -> "bool"
            value is List<*> -> {
                if (value.isEmpty()) "List<dynamic>"
                else {
                    val itemType = getDartType(value[0])
                    "List<$itemType>"
                }
            }
            value is Map<*, *> -> toPascalCase(getClassNameFromMap(value))
            else -> "dynamic"
        }
    }

    private fun getClassNameFromMap(map: Map<*, *>): String {
        // 从map内容猜测类名
        if (map.containsKey("name")) return map["name"].toString()
        if (map.containsKey("type")) return map["type"].toString()
        return "Item"
    }

    private fun toPascalCase(str: String): String {
        if (str.isBlank()) return ""
        return str.split("_")
            .filter { it.isNotBlank() }
            .joinToString("")
    }

    private fun generateConstructor(className: String, jsonMap: Map<String, Any>, dartCode: StringBuilder) {
        dartCode.append("  $className({")

        var first = true
        for ((key, _) in jsonMap) {
            if (!first) dartCode.append(", ")
            first = false
            dartCode.append("this.$key")
        }

        dartCode.append("});\n")
    }

    private fun generateFromJson(className: String, jsonMap: Map<String, Any>, dartCode: StringBuilder) {
        dartCode.append("  factory $className.fromJson(Map<String, dynamic> json) => $className(\n")

        for ((key, value) in jsonMap) {
            dartCode.append("    $key: ")

            when (value) {
                is Map<*, *> -> {
                    val nestedClassName = toPascalCase(getClassNameFromMap(value))
                    dartCode.append("json['$key'] != null ? $nestedClassName.fromJson(json['$key']) : null")
                }
                is List<*> -> {
                    if (value.isNotEmpty() && value[0] is Map<*, *>) {
                        val itemClassName = toPascalCase(getClassNameFromMap(value[0] as Map<*, *>))
                        dartCode.append("json['$key'] != null ? List<$itemClassName>.from(json['$key'].map((x) => $itemClassName.fromJson(x))) : null")
                    } else {
                        dartCode.append("json['$key']")
                    }
                }
                else -> dartCode.append("json['$key']")
            }

            dartCode.append(",\n")
        }

        dartCode.append("  );\n")
    }

    private fun generateToJson(jsonMap: Map<String, Any>, dartCode: StringBuilder) {
        dartCode.append("  Map<String, dynamic> toJson() => {\n")

        for ((key, value) in jsonMap) {
            dartCode.append("    '$key': ")

            when (value) {
                is Map<*, *> -> dartCode.append("$key?.toJson()")
                is List<*> -> {
                    if (value.isNotEmpty() && value[0] is Map<*, *>) {
                        dartCode.append("$key?.map((e) => e.toJson()).toList()")
                    } else {
                        dartCode.append(key)
                    }
                }
                else -> dartCode.append(key)
            }

            dartCode.append(",\n")
        }

        dartCode.append("  };\n")
    }

    private fun saveDartCodeToFile(project: com.intellij.openapi.project.Project, dartCode: String, className: String) {
        WriteCommandAction.runWriteCommandAction(project) {
            try {
                // 获取项目根目录
                val baseDir = project.baseDir ?: return@runWriteCommandAction

                // 创建Dart文件
                val fileName = "${className.lowercase()}.dart"
                val dartFileType = FileTypeManager.getInstance().getFileTypeByExtension("dart")

                // 使用PsiFileFactory创建新文件
                val fileFactory = PsiFileFactory.getInstance(project)
                val dartFile = fileFactory.createFileFromText(fileName, dartFileType, dartCode)

                // 查找或创建lib目录
                val psiBaseDir = PsiManager.getInstance(project).findDirectory(baseDir) ?: return@runWriteCommandAction
                var libDir = psiBaseDir.findSubdirectory("lib")
                if (libDir == null) {
                    libDir = psiBaseDir.createSubdirectory("lib")
                }

                // 添加到项目中
                val newFile = libDir.add(dartFile) as PsiFile

                // 打开文件
                val virtualFile = newFile.virtualFile ?: return@runWriteCommandAction
                CommandProcessor.getInstance().executeCommand(project, {
                    FileEditorManager.getInstance(project).openFile(virtualFile, true)
                }, "Open Dart File", null)

            } catch (e: Exception) {
                Messages.showErrorDialog("保存文件失败: ${e.message}", "错误")
            }
        }
    }
}