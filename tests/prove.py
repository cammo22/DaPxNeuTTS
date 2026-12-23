# Prove DaPxNeuTTS: cose vere, senza modello (il gated blocca i pesi in CI).
import sys; sys.path.insert(0, ".")
import dapx_neutts as d
assert d.LINGUE["Italiano"][0] == "it"
assert [v[0] for v in d.LINGUE["Italiano"][1]] == ["giulia", "marco"]
tot = sum(len(v[1]) for k, v in d.LINGUE.items() if k != "English (UK)")
assert tot == 22, tot
assert len({v[0] for v in d.LINGUE.values()}) == 10  # 9 lingue + en-GB
print("prove ok: 9 lingue, 22 voci, italiano Giulia/Marco")
