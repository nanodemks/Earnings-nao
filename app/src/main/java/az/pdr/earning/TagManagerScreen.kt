package az.pdr.earning

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun TagManagerScreen(
    modifier: Modifier = Modifier,
    data: Snapshot?,
    appPrefs: AppPrefs,
    onDataChanged: () -> Unit,
    onBack: () -> Unit
) {
    val p = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allJobs = remember(data) { data?.jobs.orEmpty() }
    val devices = remember(allJobs, appPrefs.hiddenDevices) {
        Jobs.tally(allJobs, TagKind.DEVICE).filter { it.key !in appPrefs.hiddenDevices }
    }
    val problems = remember(allJobs, appPrefs.hiddenProblems) {
        Jobs.tally(allJobs, TagKind.PROBLEM).filter { it.key !in appPrefs.hiddenProblems }
    }
    val hiddenCount = appPrefs.hiddenDevices.size + appPrefs.hiddenProblems.size

    var activeTab by remember { mutableStateOf(TagKind.DEVICE) }
    var renaming by remember { mutableStateOf<Pair<TagKind, TagStat>?>(null) }
    var draftName by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val list = if (activeTab == TagKind.DEVICE) devices else problems

    BackHandler(onBack = onBack)

    Column(
        modifier
            .fillMaxSize()
            .background(p.bg)
            .padding(horizontal = AppLayout.ScreenPadX, vertical = AppLayout.ScreenPadTop),
        verticalArrangement = Arrangement.spacedBy(AppLayout.CardGapY)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .semantics { contentDescription = "رجوع" }
                    .testTag("tags_back_button")
            ) { Glyph(IconPaths.Back, color = p.ink) }
            Text("الأجهزة والمشاكل", style = AppType.Title, color = p.ink, modifier = Modifier.weight(1f))
        }

        Text(
            "إعادة التسمية تحدّث كل العناصر المسجّلة وتدمج الوسم إذا كان الاسم موجوداً. الإخفاء يزيل الاقتراح فقط دون حذف أي عنصر.",
            style = AppType.Label,
            color = p.sub
        )

        Row(
            Modifier.fillMaxWidth().background(p.chip, RoundedCornerShape(14.dp)).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(TagKind.DEVICE to "الأجهزة (${devices.size})", TagKind.PROBLEM to "المشاكل (${problems.size})").forEach { (kind, label) ->
                val selected = activeTab == kind
                Surface(
                    onClick = { activeTab = kind },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = if (selected) p.card else p.chip,
                    contentColor = if (selected) p.ink else p.sub
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                        Text(
                            label,
                            style = AppType.Label.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        if (hiddenCount > 0) {
            Tap(
                onClick = { appPrefs.resetHiddenSuggestions() },
                color = p.card,
                modifier = Modifier.fillMaxWidth().testTag("reset_hidden_tags")
            ) {
                Glyph(IconPaths.Restore, size = 16.dp, color = p.ink)
                Text("إظهار الاقتراحات المخفية ($hiddenCount)", style = AppType.Label.copy(fontWeight = FontWeight.Bold))
            }
        }

        if (list.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = p.card,
                border = BorderStroke(1.dp, p.line)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Glyph(IconPaths.EmptyBox, size = 32.dp, color = p.sub)
                    Text("لا توجد اقتراحات بعد", style = AppType.Section, color = p.ink)
                    Text("ستظهر الأجهزة والمشاكل هنا تلقائياً عند تسجيل العناصر.", style = AppType.Label, color = p.sub)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(list, key = { "${activeTab.name}_${it.key}" }) { stat ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = p.card,
                        border = BorderStroke(1.dp, p.line)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(Jobs.isoName(stat.label), style = AppType.Body.copy(fontWeight = FontWeight.Bold), color = p.ink)
                                Text("استُخدم ${stat.count} مرة", style = AppType.Label.tabular(), color = p.sub)
                            }
                            IconButton(
                                onClick = {
                                    renaming = activeTab to stat
                                    draftName = stat.label
                                },
                                modifier = Modifier.semantics { contentDescription = "إعادة تسمية أو دمج" }
                            ) { Glyph(IconPaths.Edit, size = 18.dp, color = p.ink) }
                            IconButton(
                                onClick = { appPrefs.hideSuggestion(activeTab, stat.key) },
                                modifier = Modifier.semantics { contentDescription = "إخفاء من الاقتراحات" }
                            ) { Glyph(IconPaths.Close, size = 18.dp, color = p.sub) }
                        }
                    }
                }
            }
        }
    }

    renaming?.let { (kind, stat) ->
        AlertDialog(
            onDismissRequest = { if (!busy) renaming = null },
            containerColor = p.card,
            titleContentColor = p.ink,
            textContentColor = p.ink,
            title = { Text("إعادة تسمية أو دمج", style = AppType.Section) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "يُغيَّر في كل العناصر المسجّلة. إذا كان الاسم الجديد موجوداً فسيُدمج معه.",
                        style = AppType.Label,
                        color = p.sub
                    )
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it.take(80) },
                        singleLine = true,
                        label = { Text("الاسم الجديد") },
                        modifier = Modifier.fillMaxWidth().testTag("rename_tag_input")
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draftName.isNotBlank() && !busy,
                    onClick = {
                        val clean = Jobs.cleanTag(draftName)
                        if (clean.isEmpty()) return@TextButton
                        busy = true
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    Store.renameOrMergeTag(context, kind, stat.key, clean)
                                }
                            }.onSuccess { updated ->
                                busy = false
                                renaming = null
                                onDataChanged()
                                Toast.makeText(context, "حُدّث $updated عنصر", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                busy = false
                                Toast.makeText(context, "تعذر التحديث: ${it.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    modifier = Modifier.testTag("confirm_rename_tag")
                ) { Text("حفظ", color = p.money, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }, enabled = !busy) { Text("إلغاء", color = p.sub) }
            }
        )
    }
}
