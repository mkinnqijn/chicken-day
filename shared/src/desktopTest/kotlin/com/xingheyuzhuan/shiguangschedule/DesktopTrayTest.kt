package com.xingheyuzhuan.shiguangschedule

import java.awt.EventQueue
import java.awt.SystemTray
import java.awt.event.ActionEvent
import java.nio.file.Files
import kotlin.test.*
import org.junit.Assume.assumeTrue

class DesktopTrayTest {
    @Test fun trayRegistersAndDispatchesEveryMenuItem() {
        assumeTrue("Requires an interactive Windows shell",SystemTray.isSupported())
        val icon = Files.createTempFile("chicken-tray",".png")
        try {
            javax.imageio.ImageIO.write(java.awt.image.BufferedImage(16,16,2),"png",icon.toFile())
            EventQueue.invokeAndWait {
                val actions = mutableListOf<String>()
                val tray = SystemTray.getSystemTray()
                val item = makeTray(icon.toUri().toURL()) { actions.add(it) }
                try {
                    assertTrue(item in tray.trayIcons)
                    val menu = item.popupMenu
                    for (index in 0 until menu.itemCount) {
                        val entry = menu.getItem(index)
                        entry.dispatchEvent(ActionEvent(entry, ActionEvent.ACTION_PERFORMED,entry.actionCommand))
                    }
                    assertEquals(listOf("open","today","add","toggle","widget","pause","quit"),actions)
                } finally { tray.remove(item) }
                assertFalse(item in tray.trayIcons)
            }
        } finally { Files.deleteIfExists(icon) }
    }
}
