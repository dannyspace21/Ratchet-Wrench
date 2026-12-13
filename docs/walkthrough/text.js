// text.js — ALL the words of the walkthrough, in one place.  Edit the text between the quotes and nothing else.
// (Keep the quote marks, commas and brackets.  To use a quote mark inside a line, write it as \" .)
// Open editor.html to change the words with text boxes and see the phones update; "Copy my wording" gives this whole file back.
window.WORDS = {
  a: {
    welcome: {
      title: "Welcome to Ratchet Wrench",
      tag: "Your vehicles’ maintenance and repair log",
      head: "A quick look around",
      body: "A few short cards show where everything is. It takes under a minute, and you can skip it."
    },
    steps: [
      { title: "Your Garage", text: "This is home. You see your vehicles, what is due soon, and your recent work. Tap + at the bottom to add a vehicle. You can scan the VIN barcode instead of typing it." },
      { title: "Everything about one vehicle", text: "Tap a vehicle to open its page. Reminders shows what is due. History keeps every service. Specs and Documents hold the numbers and the owner’s manual. Tap Add Service to log work." },
      { title: "Plan your jobs", text: "The Service Board follows each job: Coming up, Get parts, In progress, Done. When you mark a job Done, it is saved to History and its reminder starts over." },
      { title: "Your parts list", text: "The Basket lists the parts a job needs. Add them from a reminder or type them in. Search opens the store’s own website. Tick each part off as you buy it." },
      { title: "Works on your phone alone", text: "No computer needed: everything stays on this phone and works offline. You can connect to your computer later to sync. Replay this walkthrough any time from Settings." }
    ],
    final: {
      art: "Add your first vehicle",
      artSub: "Scan the VIN barcode, or type it in",
      head: "Let’s set up your first vehicle",
      body: "Once it is in the Garage, open it. The app will suggest the best first steps: import your owner’s manual, Carfax report, service schedule and warranty."
    }
  },
  d: {
    tour: [
      { title: "Your vehicle’s page", text: "Everything about one vehicle lives here. Tap the mileage any time to update it." },
      { title: "Reminders", text: "What is due next, by miles or by date. They come from the maker’s service schedule, and you can add your own." },
      { title: "Parts", text: "Keep the part numbers you trust: oil, filters, bulbs, wipers. They are ready when you shop." },
      { title: "History", text: "Every service done, with its date, mileage and cost. Tap Add Service to save a new one." },
      { title: "Metrics", text: "See what the vehicle costs you: totals, cost per mile, and what you spend the most on." },
      { title: "Specs", text: "Fluids, tire sizes and bulbs. Read your owner’s manual and the app fills them in. You check each one first." },
      { title: "Documents", text: "Every manual, report and booklet you add is kept here on your phone, and opens without internet." },
      { title: "More", text: "Read the door sticker, import a Carfax report, or make a history report PDF to share or sell the vehicle." }
    ],
    list: {
      title: "Set up your CR-V",
      intro: "Each one makes the app more useful. Do them in any order, now or later.",
      cardHint: "Start with the VIN and your owner’s manual"
    },
    groups: [
      { title: "Start here", sub: "These five fill in most of the app for you", items: [
        { title: "Scan the VIN", sub: "Fills in year, make and model", more: "The VIN is the 17-character number on the dashboard by the windshield and on the door sticker. Point the camera at the barcode or the printed number and the app reads it.", where: "Edit vehicle › Scan barcode" },
        { title: "Import the owner’s manual", sub: "Fluids, tire sizes, bulbs", more: "Search for your manual on the maker’s site, then download the PDF or copy its link. The app reads it on your phone and shows each value for you to check before it is saved.", where: "Specs › Owner’s Manual" },
        { title: "Import a Carfax report", sub: "Past services and mileage", more: "Use a Carfax report if you have one. If you don’t, check carfax.com for an owner account and save the report as a PDF. The app reads it on your phone and you review every record before it is saved.", where: "More › Import Carfax" },
        { title: "Import the service schedule", sub: "A reminder for every service", more: "The schedule is in the owner’s manual or in a separate maintenance guide. Each service the maker lists becomes a reminder.", where: "Specs › Service Schedule" },
        { title: "Import the warranty", sub: "What is still covered", more: "The warranty is a separate booklet, or the warranty pages of the owner’s manual. You see how much of each coverage is left, by date or by miles.", where: "Specs › Warranty" }
      ] },
      { title: "Then add what you know", sub: "A few minutes, and the app starts working for you", items: [
        { title: "Update the mileage", sub: "So reminders know where you are", more: "Tap the mileage at the top of the vehicle page and type what the odometer says now.", where: "Vehicle page › tap the mileage" },
        { title: "Add a past service", sub: "Start your History", more: "Remember your last oil change or tire swap? Save it with its date, mileage and cost. Costs show $ and commas as you type.", where: "Add Service" },
        { title: "Add a reminder of your own", sub: "Anything not in the schedule", more: "For example: an oil change every 5,000 miles or 6 months, whichever comes first.", where: "Reminders › Add Reminder" },
        { title: "Save a part number", sub: "Ready when you shop", more: "Write down the oil, filter or bulb you use. The Basket can then search for it.", where: "Parts" }
      ] },
      { title: "Finish it off", sub: "Optional, but worth it", items: [
        { title: "Read the door sticker", sub: "Tire sizes, pressures, paint code", more: "Photograph the sticker in the door jamb. The phone reads it and fills in the specs.", where: "More › Door Sticker" },
        { title: "Turn on reminder notifications", sub: "Get told when service is due", more: "Allow notifications so the phone can tell you when something comes due, even if the app is closed.", where: "Settings › Allow notifications" },
        { title: "Connect an OBD-II adapter (optional)", sub: "Reads trouble codes", more: "If you own a Bluetooth OBD-II adapter, pair it to read warning-light codes and add them to History. You don’t need one to use the app.", where: "Settings › OBD-II adapter" }
      ] }
    ]
  }
};
