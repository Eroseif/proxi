package app.proxi.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val categories: List<Pair<String, List<String>>> = listOf(
    "Smileys" to ("😀 😃 😄 😁 😆 😅 😂 🤣 😊 😇 🙂 🙃 😉 😌 😍 🥰 😘 😗 😋 😛 😜 🤪 😎 🤩 🥳 😏 😒 😞 😔 😟 😕 🙁 😣 😖 😫 😩 🥺 😢 😭 😤 😠 😡 🤯 😳 😱 😨 😰 😥 😓 🤗 🤔 🤭 🤫 😶 😐 😑 😬 🙄 😯 😴 🤤 😷 🤒 🤕").split(" "),
    "People" to ("👶 🧒 👦 👧 🧑 👨 👩 🧔 👴 👵 👮 👷 💂 🧙 🧛 🧜 🧚 🦸 🦹 🧘 🏃 🚶 💃 🕺 👯 🤸 🚴 🏊 🙇 💁 🙋 🤷 🤦 👨‍🎓 👩‍🏫 👨‍🍳 👩‍🔧 👨‍🚀").split(" "),
    "Hearts" to ("❤️ 🧡 💛 💚 💙 💜 🖤 🤍 🤎 💔 ❣️ 💕 💞 💓 💗 💖 💘 💝 💟 ♥️ 😍 🥰 😘 💋 💌 💐 🌹 🌷").split(" "),
    "Gestures" to ("👍 👎 👌 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 🖖 👋 🤝 🙏 👏 🙌 👐 🤲 💪 ✍️ 🤳 🤌 👊 ✊ 🤛 🤜").split(" "),
    "Objects" to ("📱 💻 ⌨️ 🖥️ 📷 📸 🎥 📞 ☎️ 📺 📻 🎧 🔋 🔌 💡 🔦 📚 📖 📝 ✏️ 📌 📎 ✂️ 🔑 🔒 🔓 🎁 🎈 🎉 ⏰ ⌛ 🧭 🚗 ✈️ 🏠 ⚽ 🏀 🎮 ☕ 🍕 🍔 🍎").split(" ")
)

/** Basic Unicode emoji picker (Smileys, People, Hearts, Gestures, Objects). Works offline. */
@Composable
fun EmojiPicker(onPick: (String) -> Unit) {
    var selected by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            categories.forEachIndexed { index, (name, _) ->
                TextButton(onClick = { selected = index }) {
                    Text(
                        name,
                        fontWeight = if (index == selected) FontWeight.Bold else FontWeight.Normal,
                        color = if (index == selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(44.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 210.dp).padding(horizontal = 8.dp)
        ) {
            items(categories[selected].second) { emoji ->
                Text(emoji, fontSize = 26.sp, modifier = Modifier.clickable { onPick(emoji) }.padding(6.dp))
            }
        }
    }
}
