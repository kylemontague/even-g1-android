package com.even.g1.sample.pages

import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import com.even.g1.G1Notification

/** Notification cards, quick notes, and notification auto-display settings. */
class NotificationsPage : DemoPage {

    override val title = "Alerts"

    private var app: DemoApp? = null
    private var titleEdit: EditText? = null
    private var messageEdit: EditText? = null
    private var slotSpinner: Spinner? = null
    private var noteTitleEdit: EditText? = null
    private var noteTextEdit: EditText? = null

    override fun build(app: DemoApp): View {
        this.app = app
        val context = app.context
        val root = verticalStack(context)

        root.addFull(context.demoLabel("Send native notification cards and manage the four quick-note slots."))

        root.addFull(context.demoLabel("Notification", big = true))
        titleEdit = context.demoEdit("Title")
        titleEdit!!.setText("Standup")
        messageEdit = context.demoEdit("Message", multiline = true)
        messageEdit!!.setText("Room 4B in 5 minutes.")
        root.addFull(titleEdit!!)
        root.addFull(messageEdit!!)
        root.addFull(
            context.demoButton("Send notification") {
                app.launchSuspend("notification") {
                    app.client.sendNotification(
                        G1Notification(
                            title = titleEdit?.text?.toString().orEmpty(),
                            message = messageEdit?.text?.toString().orEmpty(),
                        ),
                    )
                    app.log("notification card sent")
                }
            },
        )

        root.addFull(context.demoLabel("Quick notes", big = true))
        slotSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                listOf("Slot 1", "Slot 2", "Slot 3", "Slot 4"),
            ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        }
        root.addFull(slotSpinner!!)
        noteTitleEdit = context.demoEdit("Note title")
        noteTitleEdit!!.setText("Gate")
        noteTextEdit = context.demoEdit("Note text")
        noteTextEdit!!.setText("Terminal 2, gate B14")
        root.addFull(noteTitleEdit!!)
        root.addFull(noteTextEdit!!)
        root.row(
            context,
            context.demoButton("Set note") {
                app.launchSuspend("set note") {
                    val slot = (slotSpinner?.selectedItemPosition ?: 0) + 1
                    app.client.setQuickNote(
                        slot,
                        noteTitleEdit?.text?.toString().orEmpty(),
                        noteTextEdit?.text?.toString().orEmpty(),
                    )
                    app.log("quick note saved to slot $slot")
                }
            },
            context.demoButton("Delete note") {
                app.launchSuspend("delete note") {
                    val slot = (slotSpinner?.selectedItemPosition ?: 0) + 1
                    app.client.deleteQuickNote(slot)
                    app.log("quick note cleared from slot $slot")
                }
            },
        )

        root.addFull(context.demoLabel("Auto display", big = true))
        root.row(
            context,
            context.demoButton("Banner 5s") {
                app.launchSuspend("auto banner") {
                    app.client.setNotificationAutoDisplay(mode = 0, staySeconds = 5)
                    app.log("auto display: banner for 5s")
                }
            },
            context.demoButton("Off") {
                app.launchSuspend("auto off") {
                    app.client.setNotificationAutoDisplay(mode = 2)
                    app.log("auto display off")
                }
            },
        )
        return pageScrollView(context).apply { addView(root) }
    }
}
