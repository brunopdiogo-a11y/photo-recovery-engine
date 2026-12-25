"""Build mobile ONNX graphs from the pinned original checkpoints."""
import collections, pickle, zipfile
import onnx, numpy as np
from onnx import helper as H, numpy_helper as NH, TensorProto as T

# Use global channel pooling on small crops. The exported cumulative-sum path
# requires more than 384 input pixels and cannot handle our 192 px portrait ROIs.
m=onnx.load('deps/naf.onnx')
g=m.graph
starts={n.name.removesuffix('/CumSum'):n.input[0] for n in g.node if n.name.endswith('/sca.0/CumSum')}
assert len(starts)==36
for n in g.node:
    if n.name.endswith('/sca.0/Pad_1'):
        src=starts[n.name.removesuffix('/Pad_1')]
        n.CopyFrom(H.make_node('GlobalAveragePool',[src],[n.output[0]],name=n.name.replace('Pad_1','PortraitPool')))
needed={x.name for x in g.output}
nodes=[]
for n in reversed(g.node):
    if needed.intersection(n.output):
        nodes.append(n)
        needed.update(n.input)
del g.node[:]
g.node.extend(reversed(nodes))
for i in list(g.initializer):
    if i.name not in needed:g.initializer.remove(i)
del g.value_info[:]
onnx.checker.check_model(m)
onnx.save(m,'models/naf.onnx')

# Read the tensor metadata without importing Torch or executing checkpoint code.
class Reader(pickle.Unpickler):
    def find_class(self,mod,name):
        if (mod,name)==('collections','OrderedDict'):return collections.OrderedDict
        if (mod,name)==('torch','FloatStorage'):return 'float'
        if (mod,name)==('torch._utils','_rebuild_tensor_v2'):
            return lambda storage,offset,shape,stride,*args: np.frombuffer(storage,'<f4',count=int(np.prod(shape)),offset=4*offset).reshape(shape)
        raise ValueError((mod,name))
    def persistent_load(self,t):
        assert t[:2]==('storage','float') and str(t[2]).isdigit()
        return z.read(prefix+'data/'+t[2])
with zipfile.ZipFile('deps/sr.pth') as z:
    entry=next(i for i in z.namelist() if i.endswith('/data.pkl'))
    prefix=entry[:-8]
    weights=Reader(z.open(entry)).load()['params']
nodes=[]; init=[]
def add(name,arr):
    init.append(NH.from_array(arr,name))
    return name
src='input'
for i in range(67):
    name='body.'+str(i)
    w=weights[name+'.weight']
    if i%2:
        node=H.make_node('PRelu',[src,add(name+'.weight',w.reshape(64,1,1))],[name])
    else:
        node=H.make_node('Conv',[src,add(name+'.weight',w),add(name+'.bias',weights[name+'.bias'])],[name],pads=[1]*4)
    nodes.append(node);src=name
nodes += [H.make_node('DepthToSpace',[src],['detail'],blocksize=4,mode='CRD'),
          H.make_node('Resize',['input','',add('scale',np.array([1,1,4,4],np.float32))],['base'],mode='nearest',coordinate_transformation_mode='asymmetric',nearest_mode='floor'),
          H.make_node('Add',['detail','base'],['output'])]
def info(name,x,y):return H.make_tensor_value_info(name,T.FLOAT,[1,3,x,y])
graph=H.make_graph(nodes,'Real-ESRGAN general x4v3',[info('input','h','w')],[info('output','h4','w4')],init)
model=H.make_model(graph,opset_imports=[H.make_opsetid('',13)],ir_version=8)
onnx.checker.check_model(model)
onnx.save(model,'models/sr.onnx')
