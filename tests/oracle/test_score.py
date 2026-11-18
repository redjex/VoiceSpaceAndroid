from itertools import product
from random import Random
from score import oracle


def distance(a,b):
    table = {(i,0): i for i in range(len(a)+1)}
    table.update({(0,j): j for j in range(len(b)+1)})
    for i,x in enumerate(a,1):
        for j,y in enumerate(b,1):
            table[i,j] = min(table[i-1,j]+1, table[i,j-1]+1, table[i-1,j-1]+(x!=y))
    return table[len(a),len(b)]


def test_product():
    rand = Random(90112)
    words = lambda: tuple(rand.choice('abc') for _ in range(rand.randrange(5)))
    for _ in range(150):
        chunks = [[words() for _ in range(rand.randint(1,4))] for _ in range(rand.randint(1,5))]
        ref = words()+words()
        expected = min(distance(sum(p,()),ref) for p in product(*chunks))
        actual, ranks = oracle(chunks,ref)
        assert expected == actual == distance(sum((c[k-1] for c,k in zip(chunks,ranks)),()),ref)


if __name__ == '__main__':
    test_product(); print('150 exhaustive comparisons passed')
