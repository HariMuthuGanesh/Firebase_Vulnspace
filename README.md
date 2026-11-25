# VulnSpace

VulnSpace helps cybersecurity community members share events and learning resources. Paste a public HTTPS link to extract a reviewable post with Firebase AI Logic. The member can correct the details before publishing to their community.

## Competition scope

The Android submission focuses on extracting useful details from a real page. Gemini classifies the link, summarizes its content and identifies supported logistics. An event can include a registration deadline and start time when the page supplies a timezone. A resource such as a tool or write-up has no event dates.

- Prefer on-device inference. Allow the Firebase SDK to use the configured cloud model when local inference is unavailable. Show the inference source returned by the SDK on the review screen.
- Count an extraction as successful only when model output passes validation. If the page or inference fails, offer retry and manual entry.
- Demonstrate an event and a resource. Compare the resulting fields against each source page and verify that missing details stay empty. Capture on-device inference on a supported physical device and cloud inference separately.

See the [hackathon guide](docs/HACKATHON.md) for setup, build commands and device acceptance checks.
