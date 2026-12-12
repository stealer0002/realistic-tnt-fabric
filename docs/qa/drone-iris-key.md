# Opening the notebook toggled shaders

1. With [Iris and a shaderpack](drone-video.md), keep K bound to both the notebook and Toggle Shaders. Carry a notebook, mark with M and exit.
2. Open and close the notebook using K. Check Iris state and the client log after each click.
3. Remove the notebook and press K with no panel open. Also test distinct bindings.

**Pass** Handled notebook clicks leave the shaderpack active. Iris still responds when there is no notebook or panel, or when its own separate key is used. Previously the first click logged “Shaders disabled!” and closing the notebook recompiled the pack.
