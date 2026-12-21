// Walkthrough.kt — the words of the first-launch walkthrough, the new-vehicle tour and the setup list (D154), and the rule
// for what counts as done.  The words are the same as docs/walkthrough/text.js, which Daniel edits and previews in
// docs/walkthrough/editor.html.  Change both together.
package com.ratchetwrench.app.domain

object Walkthrough {
    /** Words may carry Pro marks (Google Play build, D160): {PRO} and {FREE} draw a small tag; [[...]] is a sentence shown
     *  only to someone without Pro.  [ProText] reads them; with Pro (and in the direct build) every mark disappears. */
    data class Card(val title: String, val text: String)

    /** One thing to do for a vehicle.  [key] is what is remembered; [link] is an optional web address shown as a button. */
    data class Item(val key: String, val title: String, val sub: String, val more: String, val where: String, val link: String? = null,
                    /** Needs Pro in the Play build: tagged, opens the Pro page, and isn't counted until Pro is bought. */
                    val pro: Boolean = false)
    data class Group(val title: String, val sub: String, val items: List<Item>)

    // ---- First launch (A): a welcome, one card for each area, and a last card that leads into adding the first vehicle
    const val WELCOME_TITLE = "Welcome to Ratchet Wrench"
    const val WELCOME_TAG = "Your garage. Your vehicles. Your maintenance."
    val welcome = Card("A quick look around", "Grab that torque wrench and “click” below to get started.")

    /** Each card's picture is a drawn screen: garage, vehicle, board, basket, metrics (in this order). */
    val cards: List<Card> = listOf(
        Card("Your Garage", "Park your car, truck, and motorcycle all in one spot. Add your vehicles, manage upcoming maintenance the Kanban way, and keep your parts lists organized for the jobs ahead."),
        Card("Your Vehicle", "Pop that hood open and get ready! Set maintenance reminders, import your vehicle’s service schedule{PRO}, organize your parts, and keep track of its complete maintenance history. Not sure about your vehicle’s specs? We’ve got you covered."),
        Card("Time to Wrench", "The Service Board brings your upcoming maintenance and current recalls together in one place. Start a job, track your time from wrench-on to completion, and see how efficiently you get the work done. After all, it’s not just maintenance. It’s a competition against yourself!"),
        Card("Where’s That 10mm?", "Keep your parts, part numbers, and shopping lists organized in one place. Track what you need for the job, save the details, and spend less time hunting."),
        Card("Metrics, Metrics, & Metrics", "Your vehicle tells a story. See what it’s costing you! Track your maintenance spending and your time, monitor cost per mile, and discover where your money goes. The more you log, the clearer the picture gets.[[ Services by year and the records behind every number come with Pro.{PRO}]]"),
    )

    // ---- The Pro page (Google Play build only), between the last area card and the final card
    const val PRO_TITLE = "Ratchet Wrench Pro"
    const val PRO_TEXT = "Most of what you’ve seen so far is free. Pro is a one-time purchase of $4.99, with no subscription, and it adds the heavy-duty tools:"
    const val PRO_OWNED_TEXT = "Welcome to Pro! Thanks for backing an independent developer. Everything below is unlocked on this phone:"
    val proLines: List<String> = listOf(
        "Two or more vehicles",
        "Reads your owner’s manual and service schedule",
        "Photos and receipts on service records",
        "Advanced metrics and analytics",
        "Generate reports",
        "Sync with your computer (Windows or Docker)",
    )
    /** The sync line as the Google Play build shows it while computer sync is coming soon (D166). */
    const val SYNC_SOON_LINE = "Sync with your computer (coming soon)"
    fun proLines(syncSoon: Boolean): List<String> = if (syncSoon) proLines.map { if (it.startsWith("Sync with your computer")) SYNC_SOON_LINE else it } else proLines
    const val PRO_BUY = "Unlock Pro · $4.99"
    const val PRO_LATER = "Maybe later"
    const val PRO_PAYMENT = "Payment is handled by Google Play."
    const val PRO_SEE = "See what Pro adds"
    const val FINAL_ART = "Add your first vehicle"
    const val FINAL_ART_SUB = "Scan the VIN barcode or type it in"
    val final = Card("Time to get your hands dirty!", "Once your vehicle is in the Garage, we’ll walk you through the steps to build its complete profile. Add your owner’s manual{PRO}, service schedule{PRO}, Carfax history{FREE}, and warranty information{FREE} whenever you’re ready.")
    const val LOOK_AROUND = "Look around first"

    // ---- A new vehicle (D): a tour of its tabs, then the setup list
    /** The tour's eight steps.  Pictures: reminders, reminders, parts, history, metrics, specs, documents, more (in this order). */
    val tour: List<Card> = listOf(
        Card("Your Vehicle’s Home Page", "Everything about your vehicle lives here. Update the mileage, access its records, manage maintenance, and view its metrics and documents."),
        Card("Reminders", "See what’s coming due by mileage or date. Your imported service schedule{PRO} helps keep factory-recommended maintenance on track. You can also add your own reminders and customize their intervals to fit your maintenance preferences."),
        Card("Parts", "Keep track of the parts you use, from oil and filters to bulbs and wipers. Import your owner’s manual{PRO} to help populate relevant part specifications, then save part numbers and details so they’re ready when it’s time to shop or tackle your next job."),
        Card("History", "Every vehicle has a story, and yours shouldn’t start the day you bought it. Import your Carfax report{FREE} to bring in available service records and mileage history. Add your own services, dates, mileage, and costs to build a complete picture of your vehicle’s maintenance history.[[ Photos and receipts on records are Pro.{PRO}]]"),
        Card("I Love Metrics{PRO}", "Your vehicle generates a lot of data. Dive into advanced analytics, explore connected vehicle information, correlate maintenance and repair history, uncover trends, and turn raw data into meaningful intelligence. It’s not just tracking what happened. It’s understanding and seeing the bigger picture."),
        Card("Specs – Under the Hood Intelligence", "Import your owner’s manual{PRO}, service schedule{PRO}, and warranty{FREE} to keep important documents at your fingertips. Ratchet Wrench uses that information to help populate vehicle specifications, organize parts, and build maintenance reminders. Less searching, less guesswork, and more time to find that 10mm you just had in your hands."),
        Card("Documents{PRO}", "Every manual, report, and picture you add is kept here on your phone for you to manage."),
        Card("The Rest of the Toolbox", "A few more tools to keep your vehicle’s records in order. Import your Carfax history{FREE} and generate a vehicle report{PRO} you can save or share when it’s time to sell. Everything you need to tell your vehicle’s story, all in one place."),
    )

    const val LIST_TITLE = "Time to get your favorite ratchet!"
    const val SETUP_NOTE = "You can find this list any time in More."

    val groups: List<Group> = listOf(
        Group("Start here", "These five fill in most of the information", listOf(
            Item("vin", "Scan the VIN and take a picture of the door sticker", "Fills in the year, make, model, tire size, and pressure",
                "The VIN is the 17-character number on the dashboard by the windshield and on the door sticker. Point the camera at the VIN barcode, then take a picture of the door sticker.",
                "Garage › Edit vehicle"),
            Item("manual", "Import the Owner’s Manual", "Fluids, tire sizes, bulbs",
                "Search for your owner’s manual on the manufacturer’s website, then download the PDF or copy its link. The app reads it on your phone and shows each value for you to check before it is saved. Interactive manuals can’t be read yet.",
                "Specs › Owner’s Manual", pro = true),
            Item("carfax", "Import a Carfax report", "Past services and mileage",
                "Use a Carfax report if you have one. If you don’t, you can get a report directly from carfax.com if you are the owner, and save it as a PDF. The app reads it on your phone, and you review every record before it is saved.",
                "More › Import Carfax", link = "https://www.carfax.com"),
            Item("schedule", "Import the Service Schedule", "Set reminders per the manufacturer’s specifications",
                "Search for your service schedule on the manufacturer’s website, then download the PDF or copy its link. The app reads it on your phone and sets up your service reminders for you.",
                "Specs › Service Schedule", pro = true),
            Item("warranty", "Import the Warranty", "What is still covered",
                "Search for your warranty on the manufacturer’s website, then download the PDF or copy its link. This lets you see how much of each coverage is left (e.g., powertrain), by date or by miles.",
                "Specs › Warranty"),
        )),
        Group("Then add what you know", "A few minutes, and the app starts working for you", listOf(
            Item("mileage", "Update the mileage", "So reminders know where you are",
                "Tap the mileage at the top of the vehicle page and type what the odometer says now.", "Vehicle page › tap the mileage"),
            Item("service", "Add a past service", "Start your History",
                "Remember your last oil change or tire swap? Save it with its date, mileage, and cost.", "Add Service"),
            Item("reminder", "Add a reminder of your own", "Anything not in the schedule",
                "For example: an oil change every 5,000 miles or 6 months, whichever comes first.", "Reminders › Add Reminder"),
            Item("part", "Save a part number", "Ready when you shop",
                "Write down the oil, filter, or bulb you use. You can search for it directly from the Basket on Amazon, Walmart, RockAuto, and more.", "Parts"),
        )),
        Group("Finish it off", "Optional, but worth it", listOf(
            Item("notifications", "Turn on reminder notifications", "Get told when service is due",
                "Allow notifications so the phone can tell you when something comes due, even if the app is closed.", "Settings › Allow notifications"),
            Item("obd", "Connect an OBD-II adapter (optional)", "Reads trouble codes",
                "If you own a Bluetooth OBD-II adapter, pair it to read warning-light codes and add them to History.", "Settings › OBD-II adapter"),
        )),
    )

    val items: List<Item> get() = groups.flatMap { it.items }
    val total: Int get() = items.size

    /** How many of the setup items are done.  [done] may hold keys that are not items; they are ignored. */
    fun doneCount(done: Set<String>): Int = items.count { it.key in done }

    /** The list as one build shows it: the Play build hides the OBD-II item until Pulse is on. */
    fun itemsFor(play: Boolean): List<Item> = items.filter { !(play && it.key == "obd") }
    /** What counts toward "N of M done": Pro items only once Pro is bought. */
    fun counted(play: Boolean, pro: Boolean): List<Item> = itemsFor(play).filter { pro || !it.pro }
    fun doneCount(done: Set<String>, play: Boolean, pro: Boolean): Int = counted(play, pro).count { it.key in done }
}
