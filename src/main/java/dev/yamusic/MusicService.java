package dev.yamusic;

/** Which backend powers the player. */
enum MusicService {
	YANDEX("Яндекс Музыка"),
	SPOTIFY("Spotify"),
	SOUNDCLOUD("SoundCloud");

	final String label;

	MusicService(String label) {
		this.label = label;
	}

	MusicService next() {
		MusicService next = this;
		do {
			MusicService[] all = values();
			next = all[(next.ordinal() + 1) % all.length];
		} while (next == SPOTIFY);
		return next;
	}
}
