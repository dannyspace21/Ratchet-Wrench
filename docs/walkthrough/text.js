// text.js — ALL the words of the walkthrough, in one place.  Edit the text between the quotes and nothing else.
// (Keep the quote marks, commas and brackets.  To use a quote mark inside a line, write it as \" .)
// A link is written [words](https://address).  A line left empty ("") is simply not shown.
// Pro marks (Google Play build, D160): {PRO} and {FREE} draw a small tag; [[...]] is shown only without Pro.
// Open editor.html to change the words with text boxes and see the phones update; "Copy my wording" gives this whole file back.
window.WORDS = {
  a: {
    welcome: {
      title: "Welcome to Ratchet Wrench",
      tag: "Your garage. Your vehicles. Your maintenance.",
      head: "A quick look around",
      body: "Grab that torque wrench and “click” below to get started."
    },
    steps: [
      { title: "Your Garage", text: "Park your car, truck, and motorcycle all in one spot. Add your vehicles, manage upcoming maintenance the Kanban way, and keep your parts lists organized for the jobs ahead." },
      { title: "Your Vehicle", text: "Pop that hood open and get ready! Set maintenance reminders, import your vehicle’s service schedule{PRO}, organize your parts, and keep track of its complete maintenance history. Not sure about your vehicle’s specs? We’ve got you covered." },
      { title: "Time to Wrench", text: "The Service Board brings your upcoming maintenance and current recalls together in one place. Start a job, track your time from wrench-on to completion, and see how efficiently you get the work done. After all, it’s not just maintenance. It’s a competition against yourself!" },
      { title: "Where’s That 10mm?", text: "Keep your parts, part numbers, and shopping lists organized in one place. Track what you need for the job, save the details, and spend less time hunting." },
      { title: "Metrics, Metrics, & Metrics", text: "Your vehicle tells a story. See what it’s costing you! Track your maintenance spending and your time, monitor cost per mile, and discover where your money goes. The more you log, the clearer the picture gets.[[ Services by year and the records behind every number come with Pro.{PRO}]]" }
    ],
    final: {
      art: "Add your first vehicle",
      artSub: "Scan the VIN barcode or type it in",
      head: "Time to get your hands dirty!",
      body: "Once your vehicle is in the Garage, we’ll walk you through the steps to build its complete profile. Add your owner’s manual{PRO}, service schedule{PRO}, Carfax history{FREE}, and warranty information{FREE} whenever you’re ready."
    }
  },
  pro: {
    title: "Ratchet Wrench Pro",
    text: "Most of what you’ve seen so far is free. Pro is a one-time purchase of $4.99, with no subscription, and it adds the heavy-duty tools:",
    owned: "Welcome to Pro! Thanks for backing an independent developer. Everything below is unlocked on this phone:",
    lines: ["Two or more vehicles", "Reads your owner’s manual and service schedule", "Photos and receipts on service records", "Advanced metrics and analytics", "Generate reports", "Sync with your computer (Windows or Docker)"],
    buy: "Unlock Pro · $4.99", later: "Maybe later", payment: "Payment is handled by Google Play.", see: "See what Pro adds"
  },
  d: {
    tour: [
      { title: "Your Vehicle’s Home Page", text: "Everything about your vehicle lives here. Update the mileage, access its records, manage maintenance, and view its metrics and documents." },
      { title: "Reminders", text: "See what’s coming due by mileage or date. Your imported service schedule{PRO} helps keep factory-recommended maintenance on track. You can also add your own reminders and customize their intervals to fit your maintenance preferences." },
      { title: "Parts", text: "Keep track of the parts you use, from oil and filters to bulbs and wipers. Import your owner’s manual{PRO} to help populate relevant part specifications, then save part numbers and details so they’re ready when it’s time to shop or tackle your next job." },
      { title: "History", text: "Every vehicle has a story, and yours shouldn’t start the day you bought it. Import your Carfax report{FREE} to bring in available service records and mileage history. Add your own services, dates, mileage, and costs to build a complete picture of your vehicle’s maintenance history.[[ Photos and receipts on records are Pro.{PRO}]]" },
      { title: "I Love Metrics{PRO}", text: "Your vehicle generates a lot of data. Dive into advanced analytics, explore connected vehicle information, correlate maintenance and repair history, uncover trends, and turn raw data into meaningful intelligence. It’s not just tracking what happened. It’s understanding and seeing the bigger picture." },
      { title: "Specs – Under the Hood Intelligence", text: "Import your owner’s manual{PRO}, service schedule{PRO}, and warranty{FREE} to keep important documents at your fingertips. Ratchet Wrench uses that information to help populate vehicle specifications, organize parts, and build maintenance reminders. Less searching, less guesswork, and more time to find that 10mm you just had in your hands." },
      { title: "Documents{PRO}", text: "Every manual, report, and picture you add is kept here on your phone for you to manage." },
      { title: "The Rest of the Toolbox", text: "A few more tools to keep your vehicle’s records in order. Import your Carfax history{FREE} and generate a vehicle report{PRO} you can save or share when it’s time to sell. Everything you need to tell your vehicle’s story, all in one place." }
    ],
    list: {
      title: "Time to get your favorite ratchet!",
      intro: "",
      cardHint: "",
      snack: "You can find this list any time in More."
    },
    groups: [
      { title: "Start here", sub: "These five fill in most of the information", items: [
        { title: "Scan the VIN and take a picture of the door sticker", sub: "Fills in the year, make, model, tire size, and pressure", more: "The VIN is the 17-character number on the dashboard by the windshield and on the door sticker. Point the camera at the VIN barcode, then take a picture of the door sticker.", where: "Garage › Edit vehicle" },
        { title: "Import the Owner’s Manual", sub: "Fluids, tire sizes, bulbs", more: "Search for your owner’s manual on the manufacturer’s website, then download the PDF or copy its link. The app reads it on your phone and shows each value for you to check before it is saved. Interactive manuals can’t be read yet.", where: "Specs › Owner’s Manual" },
        { title: "Import a Carfax report", sub: "Past services and mileage", more: "Use a Carfax report if you have one. If you don’t, you can get a report directly from [carfax.com](https://www.carfax.com) if you are the owner, and save it as a PDF. The app reads it on your phone, and you review every record before it is saved.", where: "More › Import Carfax" },
        { title: "Import the Service Schedule", sub: "Set reminders per the manufacturer’s specifications", more: "Search for your service schedule on the manufacturer’s website, then download the PDF or copy its link. The app reads it on your phone and sets up your service reminders for you.", where: "Specs › Service Schedule" },
        { title: "Import the Warranty", sub: "What is still covered", more: "Search for your warranty on the manufacturer’s website, then download the PDF or copy its link. This lets you see how much of each coverage is left (e.g., powertrain), by date or by miles.", where: "Specs › Warranty" }
      ] },
      { title: "Then add what you know", sub: "A few minutes, and the app starts working for you", items: [
        { title: "Update the mileage", sub: "So reminders know where you are", more: "Tap the mileage at the top of the vehicle page and type what the odometer says now.", where: "Vehicle page › tap the mileage" },
        { title: "Add a past service", sub: "Start your History", more: "Remember your last oil change or tire swap? Save it with its date, mileage, and cost.", where: "Add Service" },
        { title: "Add a reminder of your own", sub: "Anything not in the schedule", more: "For example: an oil change every 5,000 miles or 6 months, whichever comes first.", where: "Reminders › Add Reminder" },
        { title: "Save a part number", sub: "Ready when you shop", more: "Write down the oil, filter, or bulb you use. You can search for it directly from the Basket on Amazon, Walmart, RockAuto, and more.", where: "Parts" }
      ] },
      { title: "Finish it off", sub: "Optional, but worth it", items: [
        { title: "Turn on reminder notifications", sub: "Get told when service is due", more: "Allow notifications so the phone can tell you when something comes due, even if the app is closed.", where: "Settings › Allow notifications" },
        { title: "Connect an OBD-II adapter (optional)", sub: "Reads trouble codes", more: "If you own a Bluetooth OBD-II adapter, pair it to read warning-light codes and add them to History.", where: "Settings › OBD-II adapter" }
      ] }
    ]
  }
};
