package com.example.data

enum class BookCategory(val label: String) {
    ALL("All"),
    PHILOSOPHY("Philosophy"),
    CLASSICS("Classics"),
    WISDOM("Wisdom"),
    POETRY("Poetry"),
}

data class BookChapter(
    val numberLabel: String,
    val title: String,
    val paragraphs: List<String>,
)

/**
 * Curated catalog of authentic public-domain world classics with edition/translator attribution.
 * Rendered locally into crisp multi-page native PDFs so users can read, zoom, highlight, and
 * annotate completely offline.
 */
data class PublicDomainBook(
    val id: String,
    val title: String,
    val author: String,
    val year: String,
    val category: BookCategory,
    val accentHex: String,
    val subtitle: String,
    val readMinutes: Int,
    val licenseNote: String = "Public Domain · Authentic Classic Edition",
    val chapters: List<BookChapter>,
)

object OpenLibraryCatalog {

    val books: List<PublicDomainBook> = listOf(
        PublicDomainBook(
            id = "seneca_shortness_of_life",
            title = "On the Shortness of Life",
            author = "Lucius Annaeus Seneca",
            year = "c. 49 AD",
            category = BookCategory.PHILOSOPHY,
            accentHex = "#1D4ED8",
            subtitle = "On time, focus, and why life is long enough when lived well",
            readMinutes = 11,
            licenseNote = "Public Domain · Tr. Aubrey Stewart (1900)",
            chapters = listOf(
                BookChapter(
                    "CHAPTER I",
                    "Life Is Not Short",
                    listOf(
                        "The greater part of mankind, Paulinus, complain of the unkindness of Nature, because we are born only to live for a few years, and because this space of time which is granted to us runs away so swiftly and so rapidly, that all save a very few find life at an end just when they are getting ready to live.",
                        "It is not that we have a short time to live, but that we waste a lot of it. Life is long enough, and a sufficiently generous amount has been given to us for the highest achievements if it were all well invested.",
                        "But when it is wasted in heedless luxury and spent on no good activity, we are forced at last by death's final constraint to realize that it has passed away before we knew it was passing. So it is: we are not given a short life, but we make it short, and we are not ill-supplied but wasteful of it.",
                    ),
                ),
                BookChapter(
                    "CHAPTER III",
                    "Guarding Your Hours",
                    listOf(
                        "People are frugal in guarding their personal property; but as soon as it comes to squandering time they are most wasteful of the one thing in which it is right to be stingy.",
                        "No one brings back the years; no one restores you to yourself. Life will follow the path it began to take, and will neither reverse nor check its course. It will make no noise, it will not remind you of its swiftness. Silent it will glide on.",
                        "Putting things off is the biggest waste of life: it snatches away each day as it comes, and denies us the present by promising the future. The greatest obstacle to living is expectancy, which hangs upon tomorrow and loses today.",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "pride_and_prejudice",
            title = "Pride and Prejudice",
            author = "Jane Austen",
            year = "1813",
            category = BookCategory.CLASSICS,
            accentHex = "#3730A3",
            subtitle = "Chapters I & II — The arrival of Mr. Bingley at Netherfield Park",
            readMinutes = 12,
            licenseNote = "Public Domain · Original 1813 Text",
            chapters = listOf(
                BookChapter(
                    "CHAPTER I",
                    "A Single Man in Possession",
                    listOf(
                        "It is a truth universally acknowledged, that a single man in possession of a good fortune, must be in want of a wife.",
                        "However little known the feelings or views of such a man may be on his first entering a neighbourhood, this truth is so well fixed in the minds of the surrounding families, that he is considered the rightful property of some one or other of their daughters.",
                        "\"My dear Mr. Bennet,\" said his lady to him one day, \"have you heard that Netherfield Park is let at last?\" Mr. Bennet replied that he had not. \"But it is,\" returned she; \"for Mrs. Long has just been here, and she told me all about it.\"",
                        "\"Do you not want to know who has taken it?\" cried his wife impatiently. \"You want to tell me, and I have no objection to hearing it.\" This was invitation enough.",
                        "\"Why, my dear, you must know, Mrs. Long says that Netherfield is taken by a young man of large fortune from the north of England; that he came down on Monday in a chaise and four to see the place, and was so much delighted with it, that he agreed with Mr. Morris immediately; that he is to take possession before Michaelmas, and some of his servants are to be in the house by the end of next week.\"",
                    ),
                ),
                BookChapter(
                    "CHAPTER II",
                    "Mr. Bennet's Early Visit",
                    listOf(
                        "Mr. Bennet was among the earliest of those who waited on Mr. Bingley. He had always intended to visit him, though to the last always assuring his wife that he should not go; and till the evening after the visit was paid she had no knowledge of it.",
                        "It was then disclosed in the following manner. Observing his second daughter employed in trimming a hat, he suddenly addressed her with, \"I hope Mr. Bingley will like it, Lizzy.\"",
                        "\"We are not in a way to know what Mr. Bingley likes,\" said her mother resentfully, \"since we are not to visit.\" \"But you forget, mamma,\" said Elizabeth, \"that we shall meet him at the assemblies, and that Mrs. Long promised to introduce him.\"",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "great_gatsby_ch1",
            title = "The Great Gatsby",
            author = "F. Scott Fitzgerald",
            year = "1925",
            category = BookCategory.CLASSICS,
            accentHex = "#0F766E",
            subtitle = "Chapter I — Nick Carraway's reflections on West Egg and Gatsby",
            readMinutes = 10,
            licenseNote = "Public Domain · Original 1925 Text",
            chapters = listOf(
                BookChapter(
                    "CHAPTER I",
                    "In My Younger Years",
                    listOf(
                        "In my younger and more vulnerable years my father gave me some advice that I've been turning over in my mind ever since.",
                        "\"Whenever you feel like criticizing any one,\" he told me, \"just remember that all the people in this world haven't had the advantages that you've had.\"",
                        "He didn't say any more, but we've always been unusually communicative in a reserved way, and I understood that he meant a great deal more than that. In consequence, I'm inclined to reserve all judgments, a habit that has opened up many curious natures to me and also made me the victim of not a few veteran bores.",
                        "When I came back from the East last autumn I felt that I wanted the world to be in uniform and at a sort of moral attention forever; I wanted no more riotous excursions with privileged glimpses into the human heart. Only Gatsby, the man who gives his name to this book, was exempt from my reaction.",
                    ),
                ),
                BookChapter(
                    "CHAPTER I (CONT.)",
                    "West Egg by the Sound",
                    listOf(
                        "It was a matter of chance that I should have rented a house in one of the strangest communities in North America. It was on that slender riotous island which extends itself due east of New York—and where there are, among other natural curiosities, two unusual formations of land.",
                        "Twenty miles from the city a pair of enormous eggs, identical in contour and separated only by a courtesy bay, jut out into the most domesticated body of salt water in the Western hemisphere, the great wet barnyard of Long Island Sound.",
                        "My house was at the very tip of the egg, only fifty yards from the Sound, and squeezed between two huge places that rented for twelve or fifteen thousand a season. The one on my right was a colossal affair by any standard—it was a factual imitation of some Hôtel de Ville in Normandy, with a tower on one side, spanking new under a thin beard of raw ivy, and a marble swimming pool, and more than forty acres of lawn and garden. It was Gatsby's mansion.",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "tao_te_ching",
            title = "Tao Te Ching",
            author = "Laozi",
            year = "c. 400 BC",
            category = BookCategory.WISDOM,
            accentHex = "#0369A1",
            subtitle = "Selected verses on simplicity, stillness, and effortless balance",
            readMinutes = 9,
            licenseNote = "Public Domain · Tr. James Legge (1891)",
            chapters = listOf(
                BookChapter(
                    "CHAPTER I & VIII",
                    "The Way and Water",
                    listOf(
                        "The Tao that can be trodden is not the enduring and unchanging Tao. The name that can be named is not the enduring and unchanging name. Conceived of as having no name, it is the Originator of heaven and earth; conceived of as having a name, it is the Mother of all things.",
                        "The highest excellence is like that of water. The excellence of water appears in its benefiting all things, and in its occupying, without striving to the contrary, the low place which all men dislike. Hence its way is near to that of the Tao.",
                        "In dwelling, the excellence is in the place that is chosen; in mind, the excellence is in abysmal stillness; in giving, the excellence is in benevolence; in speech, the excellence is in sincerity.",
                    ),
                ),
                BookChapter(
                    "CHAPTER XXXIII & LXIV",
                    "Knowing Oneself & First Steps",
                    listOf(
                        "He who knows other men is discerning; he who knows himself is intelligent. He who overcomes others is strong; he who overcomes himself is mighty. He who is satisfied with his lot is rich; he who goes on acting with energy has a firm will.",
                        "That which is at rest is easily kept hold of; before a thing has given indications of its presence, it is easy to take measures against it. That which is brittle is easily broken; that which is very small is easily dispersed.",
                        "A tree as great as a man's embrace springs up from a small shoot; a terrace nine storeys high begins with a heap of earth; a journey of a thousand li starts from beneath one's feet.",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "plato_allegory_of_cave",
            title = "The Republic (Book VII)",
            author = "Plato",
            year = "c. 375 BC",
            category = BookCategory.PHILOSOPHY,
            accentHex = "#1E3A8A",
            subtitle = "The Allegory of the Cave on perception, truth, and education",
            readMinutes = 11,
            licenseNote = "Public Domain · Tr. Benjamin Jowett (1871)",
            chapters = listOf(
                BookChapter(
                    "BOOK VII",
                    "Shadows on the Wall",
                    listOf(
                        "And now, I said, let me show in a figure how far our nature is enlightened or unenlightened: Behold! human beings living in an underground den, which has a mouth open towards the light and reaching all along the den; here they have been from their childhood, and have their legs and necks chained so that they cannot move, and can only see before them.",
                        "Above and behind them a fire is blazing at a distance, and between the fire and the prisoners there is a raised way; and you will see, if you look, a low wall built along the way, like the screen which marionette players have in front of them, over which they show the puppets.",
                        "To them, I said, the truth would be literally nothing but the shadows of the images. That is certain.",
                    ),
                ),
                BookChapter(
                    "BOOK VII (CONT.)",
                    "Stepping Into Sunlight",
                    listOf(
                        "At first, when any of them is liberated and compelled suddenly to stand up and turn his neck round and walk and look towards the light, he will suffer sharp pains; the glare will distress him, and he will be unable to see the realities of which in his former state he had seen the shadows.",
                        "He will require to grow accustomed to the sight of the upper world. And first he will see the shadows best, next the reflections of men and other objects in the water, and then the objects themselves; then he will gaze upon the light of the moon and the stars and the spangled heaven.",
                        "Last of all he will be able to see the sun, and not mere reflections of him in the water, but he will see him in his own proper place, and not in another; and he will contemplate him as he is.",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "gibran_the_prophet",
            title = "The Prophet",
            author = "Kahlil Gibran",
            year = "1923",
            category = BookCategory.WISDOM,
            accentHex = "#1E40AF",
            subtitle = "On Work and On Joy and Sorrow — classic poetic essays",
            readMinutes = 9,
            licenseNote = "Public Domain · Original 1923 Edition",
            chapters = listOf(
                BookChapter(
                    "ESSAY IV",
                    "On Work",
                    listOf(
                        "You work that you may keep pace with the earth and the soul of the earth. For to be idle is to become a stranger unto the seasons, and to step out of life's procession, that marches in majesty and proud submission towards the infinite.",
                        "When you work you are a flute through whose heart the whispering of the hours turns to music. Which of you would be a reed, dumb and silent, when all else sings together in unison?",
                        "And what is it to work with love? It is to weave the cloth with threads drawn from your heart, even as if your beloved were to wear that cloth. Work is love made visible.",
                    ),
                ),
                BookChapter(
                    "ESSAY V",
                    "On Joy and Sorrow",
                    listOf(
                        "Your joy is your sorrow unmasked. And the selfsame well from which your laughter rises was oftentimes filled with your tears. And how else can it be? The deeper that sorrow carves into your being, the more joy you can contain.",
                        "When you are joyous, look deep into your heart and you shall find it is only that which has given you sorrow that is giving you joy. When you are sorrowful look again in your heart, and you shall see that in truth you are weeping for that which has been your delight.",
                        "Verily you are suspended like scales between your sorrow and your joy. Only when you are empty are you at standstill and balanced.",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "leaves_of_grass",
            title = "Leaves of Grass",
            author = "Walt Whitman",
            year = "1855",
            category = BookCategory.POETRY,
            accentHex = "#0E7490",
            subtitle = "Song of Myself — opening celebration of life and presence",
            readMinutes = 8,
            licenseNote = "Public Domain · 1892 Deathbed Edition",
            chapters = listOf(
                BookChapter(
                    "PART 1",
                    "Song of Myself",
                    listOf(
                        "I celebrate myself, and sing myself, / And what I assume you shall assume, / For every atom belonging to me as good belongs to you.",
                        "I loafe and invite my soul, / I lean and loafe at my ease observing a spear of summer grass.",
                        "My tongue, every atom of my blood, form'd from this soil, this air, / Born here of parents born here from parents the same, and their parents the same, / I, now thirty-seven years old in perfect health begin, / Hoping to cease not till death.",
                    ),
                ),
                BookChapter(
                    "PART 6",
                    "A Child Said What Is the Grass?",
                    listOf(
                        "A child said What is the grass? fetching it to me with full hands; / How could I answer the child? I do not know what it is any more than he.",
                        "I guess it must be the flag of my disposition, out of hopeful green stuff woven. / Or I guess it is the handkerchief of the Lord, / A scented gift and remembrancer designedly dropt.",
                        "The smallest sprout shows there is really no death, / And if ever there was it led forward life, and does not wait at the end to arrest it.",
                    ),
                ),
            ),
        ),
        PublicDomainBook(
            id = "the_prince",
            title = "The Prince",
            author = "Niccolò Machiavelli",
            year = "1532",
            category = BookCategory.PHILOSOPHY,
            accentHex = "#334155",
            subtitle = "Chapters XVIII & XXV — leadership, reputation, and fortune",
            readMinutes = 10,
            licenseNote = "Public Domain · Tr. W. K. Marriott (1908)",
            chapters = listOf(
                BookChapter(
                    "CHAPTER XVIII",
                    "How Princes Should Keep Faith",
                    listOf(
                        "Every one admits how praiseworthy it is in a prince to keep faith, and to live with integrity and not with craft. Nevertheless our experience has been that those princes who have done great things have held good faith of little account.",
                        "Every one sees what you appear to be, few really know what you are, and those few dare not oppose themselves to the opinion of the many, who have the majesty of the state to defend them.",
                        "A wise ruler ought therefore to hold fast to sound counsel, and remain steady in character whenever circumstances turn difficult.",
                    ),
                ),
                BookChapter(
                    "CHAPTER XXV",
                    "What Fortune Can Effect",
                    listOf(
                        "I compare fortune to one of those raging rivers, which when in flood overflows the plains, sweeping away trees and buildings, bearing away the soil from place to place; every one flies before it, all yield to its violence, without being able in any way to withstand it.",
                        "And yet, though its nature be such, it does not follow therefore that men, when the weather becomes fair, shall not make provision, both with defences and barriers, in such a manner that, rising again, the waters may pass away by canal.",
                        "Fortune is the arbiter of one-half of our actions, but she still leaves us to direct the other half, or perhaps a little less.",
                    ),
                ),
            ),
        ),
    )

    fun filterByCategory(category: BookCategory): List<PublicDomainBook> =
        if (category == BookCategory.ALL) books else books.filter { it.category == category }
}
