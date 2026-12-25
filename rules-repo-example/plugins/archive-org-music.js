// Teatime QuickJS 公开示例插件：Internet Archive 免费公开音频库（100% 开放无版权限制）
globalThis.teatimePlugin = {
  id: "archive_org_public",
  name: "Internet Archive 公开音乐",
  version: "1.0.0",
  author: "Teatime",
  description: "通过 QuickJS 沙箱检索 Internet Archive 公开免费音频库",
  supportsChapters: false,

  async searchTracks(query, page) {
    const q = encodeURIComponent(query || "classical piano");
    const url = "https://archive.org/advancedsearch.php?q=mediatype:audio+AND+(" + q + ")" +
      "&fl[]=identifier&fl[]=title&fl[]=creator&rows=15&page=" + (Number(page) || 1) + "&output=json";
    const resp = JSON.parse(await teatime.httpGet(url));
    if (resp.status !== 200) throw new Error("Archive HTTP " + resp.status);
    const data = JSON.parse(resp.body);
    const docs = (data.response && data.response.docs) || [];
    return docs.filter(d => d.identifier && d.title).map(d => ({
      trackId: d.identifier,
      title: Array.isArray(d.title) ? d.title[0] : String(d.title),
      artist: Array.isArray(d.creator) ? d.creator[0] : (d.creator ? String(d.creator) : "Internet Archive"),
      album: "Internet Archive",
      coverUrl: "https://archive.org/services/img/" + d.identifier,
      durationMs: 0
    }));
  },

  async resolveStream(track) {
    const metaUrl = "https://archive.org/metadata/" + track.trackId;
    const resp = JSON.parse(await teatime.httpGet(metaUrl));
    if (resp.status !== 200) throw new Error("Metadata HTTP " + resp.status);
    const meta = JSON.parse(resp.body);
    const files = meta.files || [];
    const audioFile = files.find(f =>
      f.name && (f.name.toLowerCase().endsWith(".mp3") || f.name.toLowerCase().endsWith(".ogg") || f.name.toLowerCase().endsWith(".flac"))
    );
    if (!audioFile) throw new Error("该条目未包含直接可播的音频文件");
    return {
      url: "https://archive.org/download/" + track.trackId + "/" + encodeURIComponent(audioFile.name),
      mimeType: audioFile.name.toLowerCase().endsWith(".flac") ? "audio/flac" : "audio/mpeg"
    };
  }
};
