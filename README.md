# <img width="32" alt="image" src="https://user-images.githubusercontent.com/6740594/210514648-dac226c7-b12b-40f0-b0fa-9803cc2e6916.png"> SplitsTree App

[Download](https://software-ab.cs.uni-tuebingen.de/download/splitstree6/welcome.html)

The new SplitsTree App is designed as an open source project that provides a wide range of algorithms and processes for computing and working with both unrooted and rooted phylogenetic trees and networks. Much work has been invested in accommodating much larger datasets (more taxa, longer sequences, more trees, improved algorithms) than its predecessor programs, SplitsTree4 and Dendroscope3, and its user interface is based on the JavaFX library, giving it a modern look and feel.

As this is the sixth major reimplementation of SplitsTree, this is also known as SplitsTree6.

One main aim of this program is to make it easy to compute both trees and networks, hopefully encouraging researchers to use phylogenetic networks when appropriate. A second aim is to bring together the calculation of both unrooted and rooted trees and networks into one program. Moreover, the program explicitly supports the import and export of data in many different formats, making it easy to use the program in collaboration with other programs.

> SplitsTree is also available as an app for iPhone and iPad: see the [SplitsTree App page](https://husonlab.github.io/mobile-apps/splitstree.html) for a description of the app and how to get it.

> The algorithms of SplitsTree are also available in Python and R: see [below](#using-splitstree-from-python-and-r).

## User manual

More details are presented in the
[User Manual](https://husonlab.github.io/splitstree6/manual.html), which is also available as
a [pdf](https://husonlab.github.io/splitstree6/manual.pdf) and
as [markdown](https://github.com/husonlab/splitstree6/blob/main/docs/manual.md).

## Explicit representations of workflows

A key novel feature of the SplitsTree App is that all data, algorithms and parameters are explicitly modeled as a "workflow", that is, a graph that represents the provenance of a result. While a casual user will interact with the program via menu items and other controls, an advanced user can directly edit and interact with the workflow so as to setup an analysis that goes beyond the basic analyses offered by the program. Another novel feature of the program is that the workflow is analyzed so as to produce a textual representation of the analysis, together with all relevant citations, thus providing the framework for a "methods section" of a corresponding paper.

Any workflow can be saved to a file and then applied to other datasets either using SplitsTree App or using an accompanying command-line workflow runner program.

<img width="800" alt="example" src="docs/figs/workflow-tab.png">

## Using SplitsTree from Python and R

The Python package [splitstree](https://pypi.org/project/splitstree/) makes the algorithms of the SplitsTree App
available in Python. It runs the Java code of the app, and so computes the same results. It also draws trees and
networks, and produces the methods text with the relevant citations. It needs Python 3.10 and Java 17, or later versions
of them.

```
pip install "splitstree[plot]"
```

```python
import splitstree as st

splits = st.neighbor_net(st.hamming_distance(st.read("alignment.fasta")))
splits.plot().figure.savefig("network.pdf")
print(st.methods(splits))
```

In R, the package can be used through [reticulate](https://rstudio.github.io/reticulate/). See
the [user guide](https://husonlab.github.io/splitstree-py/guide.html),
the [list of algorithms](https://husonlab.github.io/splitstree-py/algorithms.html) and
the [source code](https://github.com/husonlab/splitstree-py). The version number starts with that of the SplitsTree App
inside: package 6.11.1.0 contains SplitsTree 6.11.1.

## History
Our previous program,  SplitsTree4, was designed for computing phylogenetic trees and networks from distances or aligned sequences. It was written in the early 2000's by Daniel Huson and Dave Bryant and described in [(Huson and Bryant, 2006)](https://academic.oup.com/mbe/article/23/2/254/1118872). While the program is still widely used and cited, it was designed for small datasets and the user interface, implemented using the Java Swing library, now feels minimalistic and dated. Moreover, SplitsTree4 was not designed as an open source program.
(SplitsTree5 was our first attempt to rewrite SplitsTree4, however, some unfortunate early design decisions lead to code that was difficult to extend and so we have abandoned the development of Splitstree5. We consider it an evolutionary dead end).

While SplitsTree4 was designed for unrooted phylogenetic trees and networks, another previous program Dendroscope3 [(Huson and Scornavacca, 2012)](https://academic.oup.com/sysbio/article/61/6/1061/1666897) was designed for working with rooted trees and networks. This program, too, was designed for much smaller datasets than people work with today.

## Rooted networks
Starting with release 6.6.0, SplitsTree will be using new algorithms (including OD optimization) and code for visualizing rooted phylogentic networks, both in a combining view and a transfer view, as described here: 
 [(Huson, 2025)](https://www.biorxiv.org/content/10.1101/2025.04.01.646633v1).
 Tanglegrams are now based on displacement optimization, too, using a new algorithm (Huson, Displacement optimized tanglesgrams for rooted phylogenetic trees and networks, in perparation).

## How to cite

If you use SplitsTree App, the please cite this paper:

- Daniel H. Huson and David Bryant. The SplitsTree App: interactive analysis and visualization using phylogenetic trees and networks. Nature Methods (2024) [https://doi.org/10.1038/s41592-024-02406-3](https://doi.org/10.1038/s41592-024-02406-3). [(PDF)](https://uni-tuebingen.de/securedl/sdl-eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJpYXQiOjE3NjAyNTU3MjksImV4cCI6MTc2MDM0NTcyOSwidXNlciI6MCwiZ3JvdXBzIjpbMCwtMV0sImZpbGUiOiJmaWxlYWRtaW4vVW5pX1R1ZWJpbmdlbi9GYWt1bHRhZXRlbi9JbmZvS29nbmkvV1NJL0FsZ29CaW9pbmZvL1B1YmxpY2F0aW9ucy9TcGxpdHNUcmVlLUFwcC0yMDI0LnBkZiIsInBhZ2UiOjQ2NDQ5fQ.hFqWfrWU_ouaHy2nJyMOWOngvgk4ZcBNaxszUylO9zY/SplitsTree-App-2024.pdf)

Papers associated with older versions of SplitsTree:

- Daniel H. Huson and David Bryant, Application of Phylogenetic Networks in Evolutionary Studies, Molecular Biology and Evolution, 23(2):254-267 (2006)
  [https://doi.org/10.1093/molbev/msj030](https://doi.org/10.1093/molbev/msj030)

- Daniel H. Huson, SplitsTree: analyzing and visualizing evolutionary data, Bioinformatics, 14(1):68-73 (1998)
  [https://doi.org/10.1093/bioinformatics/14.1.68](https://doi.org/10.1093/bioinformatics/14.1.68)





